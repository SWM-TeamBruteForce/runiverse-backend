package com.runiverse.running_service.application.user.command.accountdeletion;

import com.runiverse.running_service.application.match.common.AccountDeletionMatchLeaver;
import com.runiverse.running_service.application.saga.port.out.GenerateSagaIdPort;
import com.runiverse.running_service.application.saga.port.out.SaveSagaInstancePort;
import com.runiverse.running_service.application.user.port.out.CheckAccountDeletingPort;
import com.runiverse.running_service.application.user.port.out.PublishAccountCleanupRequestedPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.saga.SagaInstance;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.UUID;

// 세션 엔진의 탈퇴 접수(D-125) — 계정은 아직 지우지 않는다. 매칭 중인 신청만 여기서 정리하고, 확정된 방은 세션에 정리를 맡긴다.
// 계정은 정리 완료(14-6)를 받은 뒤에 지운다. 부르는 트랜잭션(DeleteAccountHandler) 안에서 돈다 — 사용자 잠금 아래라 접수가 겹치지 않는다
@Component
@RequiredArgsConstructor
public class AccountDeletionRequester {

    private final CheckAccountDeletingPort checkAccountDeletingPort;
    private final AccountDeletionMatchLeaver accountDeletionMatchLeaver;
    private final GenerateSagaIdPort generateSagaIdPort;
    private final SaveSagaInstancePort saveSagaInstancePort;
    private final PublishAccountCleanupRequestedPort publishAccountCleanupRequestedPort;
    // 첫 다시 보내기는 간격의 첫 칸 뒤 — 세션이 그 안에 완료를 보내지 않으면 같은 saga로 다시 보낸다(ResendAccountCleanupHandler)
    private final AccountCleanupRetryProperties retryProperties;

    public void request(UserId userId) {
        // 1. 이미 받은 탈퇴면 saga를 새로 열지 않는다 — 앞선 saga가 다시 보내기로 끝낸다
        if (checkAccountDeletingPort.isDeleting(userId)) {
            return;
        }
        // 2. 매칭 중인 신청은 메인 것이라 여기서 나간다. 확정된 방은 세션 몫이라 건너뛴다
        accountDeletionMatchLeaver.leaveIfMatching(userId);
        // 3. saga를 열고 정리 요청을 같은 트랜잭션에 쓴다 — 둘 중 하나만 남으면 다시 보내기가 짝을 잃는다
        LocalDateTime now = LocalDateTime.now();
        UUID sagaId = generateSagaIdPort.generate();
        saveSagaInstancePort.save(SagaInstance.startAccountDeletion(sagaId, userId, now, retryProperties.backoff()));
        publishAccountCleanupRequestedPort.publish(sagaId, userId, now);
    }
}
