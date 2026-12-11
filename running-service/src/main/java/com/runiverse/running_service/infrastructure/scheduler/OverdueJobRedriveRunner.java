package com.runiverse.running_service.infrastructure.scheduler;

import com.runiverse.running_service.application.scheduling.port.in.RedriveOverdueJobsUsecase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class OverdueJobRedriveRunner {

    private final RedriveOverdueJobsUsecase redriveOverdueJobsUsecase;

    // 인스턴스마다 돈다 — 같은 예약은 실행 핸들러가 잠그고 markSent로 한 번만 통과시킨다(D-128)
    @Scheduled(fixedDelayString = "${scheduling.redrive.interval}", initialDelayString = "${scheduling.redrive.interval}")
    public void redriveOnSchedule() {
        try {
            redriveOverdueJobsUsecase.redrive();
        } catch (RuntimeException e) {
            // 주기 작업이 죽어도 앱은 계속 돈다 — 밀린 예약은 그대로라 다음 주기에 다시 걸린다
            log.error("[예약] 밀린 예약 다시 실행 실패: 처리하지 못한 예외", e);
        }
    }
}
