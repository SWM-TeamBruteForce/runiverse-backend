package com.runiverse.running_service.application.user.command.accountdeletion;

import com.runiverse.running_service.application.saga.port.out.CountStalledSagaInstancesPort;
import com.runiverse.running_service.application.saga.port.out.LoadDueSagaInstancesPort;
import com.runiverse.running_service.application.user.port.in.ResendAccountCleanupUsecase;
import com.runiverse.running_service.application.user.port.out.RecordAccountDeletionMetricPort;
import com.runiverse.running_service.domain.saga.SagaInstance;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

// 탈퇴 정리 요청 다시 보내기(D-89 · D-127) — 세션이 완료를 보내지 않았거나 넘긴 자리가 남아 미룬 saga를 같은 saga ID로 다시 보낸다.
// 성공하거나 사람이 처리할 때까지 계속 보내고 자동으로 되돌리지 않는다. 인스턴스마다 돌아도 saga 잠금이 한 번만 보내게 한다
@Slf4j
@Service
@RequiredArgsConstructor
public class ResendAccountCleanupHandler implements ResendAccountCleanupUsecase {

    // 한 번에 보는 건수 — 남은 건은 다음 주기가 본다
    static final int BATCH_SIZE = 100;

    private final LoadDueSagaInstancesPort loadDueSagaInstancesPort;
    private final CountStalledSagaInstancesPort countStalledSagaInstancesPort;
    private final AccountCleanupResender accountCleanupResender;
    private final RecordAccountDeletionMetricPort recordAccountDeletionMetricPort;
    private final AccountCleanupRetryProperties properties;

    @Override
    public void resendDue() {
        LocalDateTime now = LocalDateTime.now();
        List<SagaInstance> due = loadDueSagaInstancesPort.loadDueAccountDeletions(now, BATCH_SIZE);
        for (SagaInstance saga : due) {
            resendOne(saga, now);
        }
        // 다시 보내도 끝나지 않는 탈퇴 — 세션 · Kafka · Connect가 멈췄거나 사람이 볼 건이다
        long stalled = countStalledSagaInstancesPort.countAccountDeletionsCreatedBefore(
                now.minus(properties.stalledAfter()));
        recordAccountDeletionMetricPort.stalled(stalled);
        if (stalled > 0) {
            log.warn("[회원] 탈퇴 처리가 오래 끝나지 않음 - count={}, stalledAfter={}", stalled, properties.stalledAfter());
        }
    }

    // 한 건이 실패해도 나머지는 보낸다 — 실패한 건은 시각이 그대로라 다음 주기가 다시 집는다
    private void resendOne(SagaInstance saga, LocalDateTime now) {
        try {
            accountCleanupResender.resend(saga.getSagaId(), saga.accountDeletionUserId(), now);
        } catch (RuntimeException e) {
            log.error("[회원] 탈퇴 정리 다시 요청 실패 - sagaId={}", saga.getSagaId(), e);
        }
    }
}
