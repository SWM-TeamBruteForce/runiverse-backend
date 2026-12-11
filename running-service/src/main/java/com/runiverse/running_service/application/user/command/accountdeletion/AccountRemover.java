package com.runiverse.running_service.application.user.command.accountdeletion;

import com.runiverse.running_service.application.auth.port.out.DeleteRefreshTokenPort;
import com.runiverse.running_service.application.common.port.out.FlushPendingChangesPort;
import com.runiverse.running_service.application.device.port.out.DeleteUserDevicesPort;
import com.runiverse.running_service.application.user.port.out.AccountSnapshot;
import com.runiverse.running_service.application.user.port.out.DeleteUserPort;
import com.runiverse.running_service.application.user.port.out.PublishUserChangedPort;
import com.runiverse.running_service.application.user.port.out.SaveDeletedUserPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.user.DeletedUser;
import com.runiverse.running_service.domain.user.vo.LoginType;
import com.runiverse.running_service.domain.user.vo.Provider;
import com.runiverse.running_service.domain.user.vo.ProviderId;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

// 계정을 지우는 마지막 단계 — 옛 엔진 탈퇴(12-4 한 번에)와 세션 엔진 탈퇴(정리 완료 14-6 뒤)가 함께 쓴다.
// 러닝 정리는 끝났다고 보고 부른다. 부르는 트랜잭션 안에서 돌고, 사용자는 부르는 쪽이 잠갔다
@Component
@RequiredArgsConstructor
public class AccountRemover {

    private final SaveDeletedUserPort saveDeletedUserPort;
    private final DeleteUserDevicesPort deleteUserDevicesPort;
    private final FlushPendingChangesPort flushPendingChangesPort;
    private final DeleteUserPort deleteUserPort;
    private final DeleteRefreshTokenPort deleteRefreshTokenPort;
    private final PublishUserChangedPort publishUserChangedPort;
    private final ApplicationEventPublisher eventPublisher;

    // snapshot은 지우기 전에 읽은 값이다 — 소셜 연동을 지운 뒤에는 login_type을 판정할 수 없다
    public void remove(AccountSnapshot snapshot) {
        UserId userId = new UserId(snapshot.userId());
        // 1. 스냅샷을 남긴 뒤 계정을 지운다. 기기는 FK CASCADE에 기대지 않고 먼저 지운다
        saveDeletedUserPort.saveDeletedUser(toDeletedUser(snapshot));
        deleteUserDevicesPort.deleteAll(userId);
        // 2. 앞서 미룬 변경(초대 LEFT 등)을 지금 DB에 쓴다 — 커밋까지 미루면 계정 삭제의 CASCADE가 그 행을 먼저 지워
        //    갱신이 실패한다(#116)
        flushPendingChangesPort.flushPendingChanges();
        deleteUserPort.deleteUser(userId);
        // 3. refresh를 지운다 — 세션 엔진은 접수 때 지웠지만, 그 뒤 끼인 재발급이 남겼을 수 있다
        deleteRefreshTokenPort.delete(userId);
        // 4. 러닝 세션에 탈퇴 끝을 알린다(14-2) — 같은 트랜잭션이라 롤백되면 나가지 않는다
        publishUserChangedPort.publishDeleted(userId);
        // 5. 카카오 연동은 커밋 뒤에 끊는다 — 여기서 끊으면 탈퇴가 롤백돼도 되살릴 수 없다
        if (snapshot.provider() == Provider.KAKAO) {
            eventPublisher.publishEvent(new KakaoUnlinkRequestedEvent(new ProviderId(snapshot.providerId())));
        }
    }

    private DeletedUser toDeletedUser(AccountSnapshot snapshot) {
        LoginType loginType = LoginType.from(snapshot.provider());
        if (!snapshot.hasOnboarded()) {
            return DeletedUser.ofNotOnboarded(
                    snapshot.userId(), snapshot.email(), loginType, snapshot.joinedAt());
        }
        return DeletedUser.ofOnboarded(
                snapshot.userId(), snapshot.email(),
                snapshot.nickname(), snapshot.gender(), snapshot.birthday(),
                snapshot.avgPace(), snapshot.weight(), snapshot.height(),
                loginType, snapshot.joinedAt());
    }
}
