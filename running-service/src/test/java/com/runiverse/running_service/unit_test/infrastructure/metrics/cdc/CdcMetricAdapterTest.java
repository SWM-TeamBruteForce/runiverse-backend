package com.runiverse.running_service.unit_test.infrastructure.metrics.cdc;

import com.runiverse.running_service.infrastructure.metrics.cdc.CdcMetricAdapter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("CDC 지표 어댑터 단위 테스트")
class CdcMetricAdapterTest {

    private static final String HEARTBEAT_AGE = "runiverse.cdc.heartbeat.age";

    @Test
    @DisplayName("재기 전에는 NaN이고, 잰 나이를 초로 내놓는다")
    void exposesAgeInSeconds() {
        // given
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CdcMetricAdapter adapter = new CdcMetricAdapter(registry);

        // then -> 재기 전 값으로 알람이 울리지 않는다
        assertThat(registry.get(HEARTBEAT_AGE).gauge().value()).isNaN();

        // when
        adapter.heartbeatAge(Duration.ofMillis(61_500));

        // then
        assertThat(registry.get(HEARTBEAT_AGE).gauge().value()).isEqualTo(61.5);
    }

    @Test
    @DisplayName("heartbeat가 없으면 +Inf라 '≥ 3분' 알람이 울린다")
    void missingIsInfinite() {
        // given
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CdcMetricAdapter adapter = new CdcMetricAdapter(registry);

        // when
        adapter.heartbeatMissing();

        // then
        assertThat(registry.get(HEARTBEAT_AGE).gauge().value()).isInfinite().isPositive();
    }
}
