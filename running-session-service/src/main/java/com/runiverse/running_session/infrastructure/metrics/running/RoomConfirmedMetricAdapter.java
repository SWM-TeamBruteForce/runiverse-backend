package com.runiverse.running_session.infrastructure.metrics.running;

import com.runiverse.running_session.application.running.port.out.RecordRoomConfirmedMetricPort;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

@Component
@RequiredArgsConstructor
public class RoomConfirmedMetricAdapter implements RecordRoomConfirmedMetricPort {

    private static final String LAG = "runiverse.running.room.confirmed.lag";
    // 정상은 1초 안팎, CDC · 컨슈머가 멈추면 분 단위로 늘어난다 — 메인 replica.lag과 같은 범위로 묶는다
    private static final Duration MIN_EXPECTED = Duration.ofMillis(10);
    private static final Duration MAX_EXPECTED = Duration.ofHours(1);
    private final MeterRegistry meterRegistry;

    @Override
    public void confirmed(Instant occurredAt, Instant completedAt, boolean success) {
        // 서버 사이 시계가 어긋나 음수가 나오면 0으로 본다 — 버리면 받은 횟수가 빠진다
        Duration lag = Duration.between(occurredAt, completedAt);
        Timer.builder(LAG)
                .tag("result", success ? "success" : "failure")
                .publishPercentileHistogram()
                .minimumExpectedValue(MIN_EXPECTED)
                .maximumExpectedValue(MAX_EXPECTED)
                .register(meterRegistry)
                .record(lag.isNegative() ? Duration.ZERO : lag);
    }
}
