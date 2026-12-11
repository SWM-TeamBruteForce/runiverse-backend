package com.runiverse.running_session.infrastructure.scheduler;

import com.runiverse.running_session.application.running.port.in.SweepStaleSoloRoomsUsecase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// 혼자 달리기 청소기 — 강제 종료 예약이 없는 혼자 달리기를 시작 + 6시간 뒤에 닫는다(D-122, runtime 「강제 종료 · 청소기」)
@Slf4j
@Component
@RequiredArgsConstructor
public class SoloRunningSweeper {

    private final SweepStaleSoloRoomsUsecase sweepStaleSoloRoomsUsecase;

    @Scheduled(fixedDelayString = "${running-solo-sweep.interval}",
            initialDelayString = "${running-solo-sweep.interval}")
    public void sweep() {
        try {
            sweepStaleSoloRoomsUsecase.sweep();
        } catch (RuntimeException e) {
            // 스케줄러 스레드로 올라가면 로그 없이 다음 주기만 돈다
            log.error("[러닝] 혼자 달리기 청소 실패: 처리하지 못한 예외", e);
        }
    }
}
