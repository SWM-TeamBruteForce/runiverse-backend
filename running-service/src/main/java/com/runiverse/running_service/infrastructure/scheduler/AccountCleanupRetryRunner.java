package com.runiverse.running_service.infrastructure.scheduler;

import com.runiverse.running_service.application.user.port.in.ResendAccountCleanupUsecase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AccountCleanupRetryRunner {

    private final ResendAccountCleanupUsecase resendAccountCleanupUsecase;

    // 인스턴스마다 돈다 — 같은 saga는 잠금 뒤 시각을 다시 봐 한 번만 보낸다(D-127)
    @Scheduled(fixedDelayString = "${account-deletion.cleanup-retry.interval}",
            initialDelayString = "${account-deletion.cleanup-retry.interval}")
    public void resendOnSchedule() {
        try {
            resendAccountCleanupUsecase.resendDue();
        } catch (RuntimeException e) {
            // 주기 작업이 죽어도 앱은 계속 돈다 — 보내지 못한 건은 시각이 그대로라 다음 주기에 다시 걸린다
            log.error("[회원] 탈퇴 정리 다시 요청 실패: 처리하지 못한 예외", e);
        }
    }
}
