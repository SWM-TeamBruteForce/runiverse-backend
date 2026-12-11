package com.runiverse.running_session.application.cdc.command.heartbeat;

import com.runiverse.running_session.application.cdc.port.in.RecordCdcHeartbeatAgeUsecase;
import com.runiverse.running_session.application.cdc.port.out.LoadLatestCdcHeartbeatPort;
import com.runiverse.running_session.application.cdc.port.out.RecordCdcMetricPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

// 러닝 DB 커넥터 heartbeat 나이(D-134) — 커넥터가 1분마다 러닝 DB cdc_heartbeats에 쓰는 줄의 마지막 시각으로 본다.
// 줄이 새로 생긴다는 것은 커넥터 태스크가 살아 러닝 DB 슬롯을 읽고 있다는 뜻이다 — 멈추면 결과 · 콤보 · 정리 완료가 메인에 가지 않는다.
// 인스턴스마다 같은 표를 보므로 알람은 max로 본다. 긁을 때 DB를 읽지 않도록 주기 작업이 잰 값을 넣어 둔다
@Slf4j
@Service
@RequiredArgsConstructor
public class RecordCdcHeartbeatAgeHandler implements RecordCdcHeartbeatAgeUsecase {

    private final LoadLatestCdcHeartbeatPort loadLatestCdcHeartbeatPort;
    private final RecordCdcMetricPort recordCdcMetricPort;

    @Override
    public void record() {
        Optional<LocalDateTime> latest = loadLatestCdcHeartbeatPort.loadLatest();
        if (latest.isEmpty()) {
            log.warn("[CDC] heartbeat 없음: 러닝 DB 커넥터가 heartbeat를 한 번도 쓰지 않음");
            recordCdcMetricPort.heartbeatMissing();
            return;
        }
        // 커넥터와 앱의 시계가 조금 어긋나 미래 시각이면 0으로 본다
        Duration age = Duration.between(latest.get(), LocalDateTime.now());
        recordCdcMetricPort.heartbeatAge(age.isNegative() ? Duration.ZERO : age);
    }
}
