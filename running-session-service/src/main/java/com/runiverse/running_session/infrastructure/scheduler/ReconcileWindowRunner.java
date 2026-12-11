package com.runiverse.running_session.infrastructure.scheduler;

import com.runiverse.running_session.application.running.port.in.CountReconcileWindowUsecase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class ReconcileWindowRunner {

    private final CountReconcileWindowUsecase countReconcileWindowUsecase;

    // 인스턴스마다 돈다 — 읽기만 해서 겹쳐도 해가 없다(D-131)
    @Scheduled(fixedDelayString = "${reconcile.interval}", initialDelayString = "${reconcile.interval}")
    public void countOnSchedule() {
        try {
            countReconcileWindowUsecase.count();
        } catch (RuntimeException e) {
            // 세지 못하면 게이지는 지난 값에 머문다 — 다음 주기에 다시 센다
            log.error("[러닝] 대조 창 세기 실패: 처리하지 못한 예외", e);
        }
    }
}
