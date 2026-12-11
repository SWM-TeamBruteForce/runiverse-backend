package com.runiverse.running_session.unit_test.infrastructure.metrics.running;

import com.runiverse.running_session.application.running.command.reconcile.ReconcileCounts;
import com.runiverse.running_session.infrastructure.metrics.running.ReconcileMetricAdapter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("대조 지표 어댑터 단위 테스트")
class ReconcileMetricAdapterTest {

    private static final String COUNT = "runiverse.running.reconcile.count";

    @Test
    @DisplayName("처음엔 0이고, 마지막으로 센 수를 kind 태그로 갈라 내놓는다")
    void exposesLastCountsByKind() {
        // given
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ReconcileMetricAdapter adapter = new ReconcileMetricAdapter(registry);

        // then -> 세기 전에도 시계열이 있어 두 앱의 차이가 '값 없음'으로 빠지지 않는다
        assertThat(registry.get(COUNT).tag("kind", "records").gauge().value()).isZero();

        // when
        adapter.windowCounts(new ReconcileCounts(3, 4, 120, 2));

        // then
        assertThat(registry.get(COUNT).tag("kind", "records").gauge().value()).isEqualTo(3.0);
        assertThat(registry.get(COUNT).tag("kind", "segments").gauge().value()).isEqualTo(4.0);
        assertThat(registry.get(COUNT).tag("kind", "splits").gauge().value()).isEqualTo(120.0);
        assertThat(registry.get(COUNT).tag("kind", "combos").gauge().value()).isEqualTo(2.0);
    }
}
