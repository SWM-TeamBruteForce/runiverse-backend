package com.runiverse.running_session.unit_test.infrastructure.metrics.running;

import com.runiverse.running_session.infrastructure.metrics.running.RoomConfirmedMetricAdapter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("방 확정 받기 지연 지표 어댑터 단위 테스트")
class RoomConfirmedMetricAdapterTest {

    private static final String LAG = "runiverse.running.room.confirmed.lag";
    private static final Instant OCCURRED_AT = Instant.parse("2026-12-09T10:00:00Z");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final RoomConfirmedMetricAdapter adapter = new RoomConfirmedMetricAdapter(registry);

    @Test
    @DisplayName("레코드 시각부터 처리가 끝날 때까지를 결과 태그로 갈라 잰다")
    void recordsLagByResult() {
        // when
        adapter.confirmed(OCCURRED_AT, OCCURRED_AT.plusMillis(1_500), true);
        adapter.confirmed(OCCURRED_AT, OCCURRED_AT.plusSeconds(90), false);

        // then
        Timer success = registry.get(LAG).tag("result", "success").timer();
        Timer failure = registry.get(LAG).tag("result", "failure").timer();
        assertThat(success.count()).isEqualTo(1);
        assertThat(success.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(1_500);
        assertThat(failure.max(TimeUnit.SECONDS)).isEqualTo(90);
    }

    @Test
    @DisplayName("시계가 어긋나 음수면 버리지 않고 0으로 센다")
    void clampsNegativeToZero() {
        // when
        adapter.confirmed(OCCURRED_AT, OCCURRED_AT.minusSeconds(1), true);

        // then
        Timer success = registry.get(LAG).tag("result", "success").timer();
        assertThat(success.count()).isEqualTo(1);
        assertThat(success.totalTime(TimeUnit.MILLISECONDS)).isZero();
    }
}
