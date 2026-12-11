package com.runiverse.running_service.unit_test.infrastructure.metrics.running;

import com.runiverse.running_service.application.running.port.out.ReplicaEvent;
import com.runiverse.running_service.infrastructure.metrics.running.ReplicaMetricAdapter;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("러닝 결과 반영 메트릭 어댑터 단위 테스트")
class ReplicaMetricAdapterTest {

    private static final String LAG = "runiverse.running.replica.lag";
    private static final Instant OCCURRED_AT = Instant.parse("2026-12-01T12:42:10Z");

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ReplicaMetricAdapter adapter = new ReplicaMetricAdapter(registry);

    private Timer lag(String event, String result) {
        return registry.get(LAG).tag("event", event).tag("result", result).timer();
    }

    @Test
    @DisplayName("이벤트 발생부터 반영이 끝난 때까지를 이벤트 종류 · 결과 태그로 잰다")
    void recordsLagByEventAndResult() {
        // when
        adapter.applied(ReplicaEvent.PARTICIPANT_RESULT, OCCURRED_AT, OCCURRED_AT.plusMillis(1_500), true);
        adapter.applied(ReplicaEvent.ROOM_COMBOS, OCCURRED_AT, OCCURRED_AT.plusSeconds(3), false);

        // then
        Timer result = lag("participant_result", "success");
        assertThat(result.count()).isEqualTo(1);
        assertThat(result.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(1_500);
        Timer combos = lag("room_combos", "failure");
        assertThat(combos.count()).isEqualTo(1);
        assertThat(combos.totalTime(TimeUnit.MILLISECONDS)).isEqualTo(3_000);
    }

    @Test
    @DisplayName("서버 사이 시계가 어긋나 음수가 나오면 0으로 센다 — 횟수는 빠지지 않는다")
    void clampsNegativeLagToZero() {
        // when
        adapter.applied(ReplicaEvent.PARTICIPANT_RESULT, OCCURRED_AT, OCCURRED_AT.minusMillis(200), true);

        // then
        Timer timer = lag("participant_result", "success");
        assertThat(timer.count()).isEqualTo(1);
        assertThat(timer.totalTime(TimeUnit.MILLISECONDS)).isZero();
    }
}
