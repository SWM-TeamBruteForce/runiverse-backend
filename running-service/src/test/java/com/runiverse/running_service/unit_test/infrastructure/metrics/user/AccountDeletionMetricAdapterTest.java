package com.runiverse.running_service.unit_test.infrastructure.metrics.user;

import com.runiverse.running_service.infrastructure.metrics.user.AccountDeletionMetricAdapter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("탈퇴 지표 어댑터 단위 테스트")
class AccountDeletionMetricAdapterTest {

    private static final String STALLED = "runiverse.user.deletion.stalled";

    @Test
    @DisplayName("멈춘 탈퇴 수는 처음 0이고, 마지막으로 센 값을 게이지로 내놓는다")
    void exposesLastStalledCount() {
        // given
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        AccountDeletionMetricAdapter adapter = new AccountDeletionMetricAdapter(registry);

        // then -> 다시 보내기가 돌기 전에도 시계열이 있어 알람이 '값 없음'으로 빠지지 않는다
        assertThat(registry.get(STALLED).gauge().value()).isZero();

        // when
        adapter.stalled(3);
        // then
        assertThat(registry.get(STALLED).gauge().value()).isEqualTo(3.0);

        // when -> 풀리면 다시 0
        adapter.stalled(0);
        // then
        assertThat(registry.get(STALLED).gauge().value()).isZero();
    }
}
