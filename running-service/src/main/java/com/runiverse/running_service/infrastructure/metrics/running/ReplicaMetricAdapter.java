package com.runiverse.running_service.infrastructure.metrics.running;

import com.runiverse.running_service.application.running.port.out.RecordReplicaMetricPort;
import com.runiverse.running_service.application.running.port.out.ReplicaEvent;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

@Component
@RequiredArgsConstructor
public class ReplicaMetricAdapter implements RecordReplicaMetricPort {

    private static final String LAG = "runiverse.running.replica.lag";
    // 정상은 1초 안팎, CDC · 컨슈머가 멈추면 분 단위로 늘어난다 — 그 범위로 구간을 묶는다
    private static final Duration MIN_EXPECTED = Duration.ofMillis(10);
    private static final Duration MAX_EXPECTED = Duration.ofHours(1);
    private final MeterRegistry meterRegistry;

    @Override
    public void applied(ReplicaEvent event, Instant occurredAt, Instant completedAt, boolean success) {
        // 서버 사이 시계가 어긋나 음수가 나오면 0으로 본다 — 버리면 반영 횟수가 빠진다
        Duration lag = Duration.between(occurredAt, completedAt);
        Timer.builder(LAG)
                .tag("event", event.name().toLowerCase(Locale.ROOT))
                .tag("result", success ? "success" : "failure")
                .publishPercentileHistogram()
                .minimumExpectedValue(MIN_EXPECTED)
                .maximumExpectedValue(MAX_EXPECTED)
                .register(meterRegistry)
                .record(lag.isNegative() ? Duration.ZERO : lag);
    }
}
