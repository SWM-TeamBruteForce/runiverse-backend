package com.runiverse.running_session.infrastructure.scheduler;

import com.runiverse.running_session.application.scheduling.port.in.SweepOverdueJobsUsecase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// 타이머는 사본이라 놓칠 수 있다 — 커밋 뒤 등록 전에 죽었거나, 전파가 버려졌거나, 실행이 실패해 되돌아간 예약.
// 부팅 복구는 뜰 때 한 번뿐이라 이것이 그 사이를 메운다(runtime 「강제 종료 · 청소기」)
@Slf4j
@Component
@RequiredArgsConstructor
public class OverdueJobSweeper {

    private final SweepOverdueJobsUsecase sweepOverdueJobsUsecase;

    @Scheduled(fixedDelayString = "${running-schedule.sweep-interval}",
            initialDelayString = "${running-schedule.sweep-interval}")
    public void sweep() {
        try {
            sweepOverdueJobsUsecase.sweep();
        } catch (RuntimeException e) {
            // 스케줄러 스레드로 올라가면 로그 없이 다음 주기만 돈다
            log.error("[예약] 밀린 예약 훑기 실패: 처리하지 못한 예외", e);
        }
    }
}
