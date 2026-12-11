package com.runiverse.running_service.unit_test.infrastructure.metrics.scheduling;

import com.runiverse.running_service.infrastructure.metrics.scheduling.SchedulingMetricAdapter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("예약 지표 어댑터 단위 테스트")
class SchedulingMetricAdapterTest {

    @Test
    @DisplayName("멈춘 예약 · 마감 누락 방 수는 처음 0이고 마지막으로 센 값을 게이지로 내놓는다")
    void exposesLastCounts() {
        // given
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        SchedulingMetricAdapter adapter = new SchedulingMetricAdapter(registry);

        // then -> 주기 작업이 돌기 전에도 시계열이 있어 알람이 '값 없음'으로 빠지지 않는다
        assertThat(registry.get("runiverse.scheduling.jobs.stuck").gauge().value()).isZero();
        assertThat(registry.get("runiverse.match.close.overdue").gauge().value()).isZero();

        // when
        adapter.stuckJobs(2);
        adapter.overdueMatchingRooms(1);

        // then
        assertThat(registry.get("runiverse.scheduling.jobs.stuck").gauge().value()).isEqualTo(2.0);
        assertThat(registry.get("runiverse.match.close.overdue").gauge().value()).isEqualTo(1.0);
    }
}
