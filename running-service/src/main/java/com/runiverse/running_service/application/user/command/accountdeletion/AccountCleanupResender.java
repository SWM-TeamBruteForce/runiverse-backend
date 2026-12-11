package com.runiverse.running_service.application.user.command.accountdeletion;

import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.saga.port.out.LockSagaInstancePort;
import com.runiverse.running_service.application.saga.port.out.UpdateSagaInstancePort;
import com.runiverse.running_service.application.user.port.out.PublishAccountCleanupRequestedPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.saga.SagaInstance;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

// 탈퇴 saga 하나의 정리 요청을 다시 쓴다(D-89 · D-127) — saga마다 트랜잭션을 따로 둬 한 건의 실패가 다른 건을 막지 않는다
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountCleanupResender {

    private final LockUserPort lockUserPort;
    private final LockSagaInstancePort lockSagaInstancePort;
    private final UpdateSagaInstancePort updateSagaInstancePort;
    private final PublishAccountCleanupRequestedPort publishAccountCleanupRequestedPort;
    private final AccountCleanupRetryProperties properties;

    // 다시 보냈으면 true. 정리 완료 받기와 같은 사용자 → saga 순서로 잠근 뒤 다시 본다 —
    // 잠그기 전에 완료가 끝냈거나 다른 인스턴스가 먼저 보내 시각이 밀렸으면 보내지 않는다
    @Transactional
    public boolean resend(UUID sagaId, UserId userId, LocalDateTime now) {
        lockUserPort.lock(userId);
        Optional<SagaInstance> locked = lockSagaInstancePort.lockById(sagaId);
        if (locked.isEmpty() || !locked.get().isDueAt(now)) {
            log.info("[회원] 탈퇴 정리 다시 요청 건너뜀: 이미 끝났거나 다시 보낼 때가 아님 - userId={}, sagaId={}",
                    userId.value(), sagaId);
            return false;
        }
        SagaInstance saga = locked.get();
        saga.retry(now, properties.backoff());
        updateSagaInstancePort.update(saga);
        publishAccountCleanupRequestedPort.publish(sagaId, userId, now);
        log.info("[회원] 탈퇴 정리 다시 요청 - userId={}, sagaId={}, attempts={}, nextRetryAt={}",
                userId.value(), sagaId, saga.getAttempts(), saga.getNextRetryAt().orElse(null));
        return true;
    }
}
