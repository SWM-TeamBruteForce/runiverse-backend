package com.runiverse.running_service.infrastructure.scheduler;

import com.runiverse.running_service.application.cdc.port.in.RecordCdcHeartbeatAgeUsecase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// CDC가 붙은 환경(E2E · test · 운영)에서만 켠다 — 로컬처럼 cdc_heartbeats 표가 없으면 주기마다 조회가 실패한다(D-129)
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "cdc.heartbeat-monitor.enabled", havingValue = "true")
public class CdcHeartbeatAgeRunner {

    private final RecordCdcHeartbeatAgeUsecase recordCdcHeartbeatAgeUsecase;

    @Scheduled(fixedDelayString = "${cdc.heartbeat-monitor.interval}", initialDelayString = "${cdc.heartbeat-monitor.interval}")
    public void recordOnSchedule() {
        try {
            recordCdcHeartbeatAgeUsecase.record();
        } catch (RuntimeException e) {
            // 재지 못하면 게이지는 지난 값에 머문다 — 다음 주기에 다시 잰다
            log.error("[CDC] heartbeat 나이 재기 실패: 처리하지 못한 예외", e);
        }
    }
}
