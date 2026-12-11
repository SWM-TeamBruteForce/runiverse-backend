package com.runiverse.running_service.application.user.command.accountdeletion;

import com.runiverse.running_service.application.auth.port.out.BlockAccessTokenPort;
import com.runiverse.running_service.application.auth.port.out.DeleteRefreshTokenPort;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.running.command.accountdeletion.SettleRunningForAccountDeletionCommand;
import com.runiverse.running_service.application.running.exception.RunningFinishInProgressException;
import com.runiverse.running_service.application.running.exception.RunningTrackUnavailableException;
import com.runiverse.running_service.application.running.port.in.SettleRunningForAccountDeletionUsecase;
import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.runiverse.running_service.application.user.exception.AccountDeletionUnavailableException;
import com.runiverse.running_service.application.user.exception.UserNotFoundException;
import com.runiverse.running_service.application.user.port.in.DeleteAccountUsecase;
import com.runiverse.running_service.application.user.port.out.AccountSnapshot;
import com.runiverse.running_service.application.user.port.out.LoadAccountSnapshotPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class DeleteAccountHandler implements DeleteAccountUsecase {

    private final LockUserPort lockUserPort;
    private final LoadAccountSnapshotPort loadAccountSnapshotPort;
    private final SettleRunningForAccountDeletionUsecase settleRunningForAccountDeletionUsecase;
    private final DeleteRefreshTokenPort deleteRefreshTokenPort;
    private final BlockAccessTokenPort blockAccessTokenPort;
    private final LoadRunningEnginePort loadRunningEnginePort;
    private final AccountDeletionRequester accountDeletionRequester;
    private final AccountRemover accountRemover;

    @Override
    public void handle(DeleteAccountCommand command) {
        UserId userId = new UserId(command.userId());
        // 0. 같은 유저의 기기 등록과 줄 세운다 — 탈퇴 중에 기기 행이 새로 생기지 않게 한다
        lockUserPort.lock(userId);
        // 1. 지우기 전에 한 번에 읽는다 — 소셜 연동을 지운 뒤에는 login_type을 판정할 수 없다
        AccountSnapshot snapshot = loadAccountSnapshotPort.loadAccountSnapshot(userId)
                .orElseThrow(UserNotFoundException::new);
        // 2. 세션 엔진이면 접수만 한다(D-125) — 세션이 맡은 러닝을 정리한 뒤(14-6) 지운다. 응답은 같은 204이고,
        //    토큰은 지금 막는다. 스위치는 열린 방이 없을 때만 바꿔(maintenance-checklist) 지금 값으로 본다
        if (loadRunningEnginePort.load().isSession()) {
            accountDeletionRequester.request(userId);
            revokeTokens(userId, command.accessTokenId());
            return;
        }
        // 3. 진행 중인 러닝·매칭을 먼저 정리한다. 트랙을 못 읽은 장애와, 다른 연결이 그 러닝을 끝내는 중(끝내기 임대, D-82)인 경우는
        //    WS용 코드(RUNNING_TRACK_UNAVAILABLE)라 탈퇴용 일시 장애로 바꿔 던진다 — 그대로 흘리면 REST에서 500으로 가려진다
        try {
            settleRunningForAccountDeletionUsecase.handle(
                    new SettleRunningForAccountDeletionCommand(command.userId()));
        } catch (RunningTrackUnavailableException | RunningFinishInProgressException e) {
            throw new AccountDeletionUnavailableException();
        }
        // 4. 계정을 지우고(스냅샷 · 기기 · 사용자 · refresh · 탈퇴 끝 알림 · 카카오) 요청 access를 막는다
        accountRemover.remove(snapshot);
        blockAccessTokenPort.block(command.accessTokenId());
    }

    // 로그아웃과 같은 두 단계 — refresh를 지우고 지금 access를 막는다
    private void revokeTokens(UserId userId, String accessTokenId) {
        deleteRefreshTokenPort.delete(userId);
        blockAccessTokenPort.block(accessTokenId);
    }
}
