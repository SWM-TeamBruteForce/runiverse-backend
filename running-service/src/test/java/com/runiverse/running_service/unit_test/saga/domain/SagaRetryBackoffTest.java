package com.runiverse.running_service.unit_test.saga.domain;

import com.runiverse.running_service.domain.saga.exception.InvalidSagaRetryBackoffException;
import com.runiverse.running_service.domain.saga.vo.SagaRetryBackoff;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("saga 다시 보내기 간격 단위 테스트")
class SagaRetryBackoffTest {

    private static final SagaRetryBackoff BACKOFF = new SagaRetryBackoff(Duration.ofMinutes(1), Duration.ofMinutes(30));

    @Test
    @DisplayName("1 · 2 · 4 · 8 · 16분, 그 뒤로는 30분이다(D-89)")
    void doublesUpToMax() {
        assertThat(BACKOFF.delayAfter(1)).isEqualTo(Duration.ofMinutes(1));
        assertThat(BACKOFF.delayAfter(2)).isEqualTo(Duration.ofMinutes(2));
        assertThat(BACKOFF.delayAfter(3)).isEqualTo(Duration.ofMinutes(4));
        assertThat(BACKOFF.delayAfter(4)).isEqualTo(Duration.ofMinutes(8));
        assertThat(BACKOFF.delayAfter(5)).isEqualTo(Duration.ofMinutes(16));
        assertThat(BACKOFF.delayAfter(6)).isEqualTo(Duration.ofMinutes(30));
        assertThat(BACKOFF.delayAfter(7)).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    @DisplayName("시도가 아주 많아도 넘치지 않고 상한이다")
    void staysAtMaxForManyAttempts() {
        assertThat(BACKOFF.delayAfter(Integer.MAX_VALUE)).isEqualTo(Duration.ofMinutes(30));
    }

    @Test
    @DisplayName("기준이 0 이하이거나 상한이 기준보다 작으면 만들지 않는다")
    void rejectsInvalidRange() {
        assertThatThrownBy(() -> new SagaRetryBackoff(Duration.ZERO, Duration.ofMinutes(30)))
                .isInstanceOf(InvalidSagaRetryBackoffException.class);
        assertThatThrownBy(() -> new SagaRetryBackoff(Duration.ofMinutes(-1), Duration.ofMinutes(30)))
                .isInstanceOf(InvalidSagaRetryBackoffException.class);
        assertThatThrownBy(() -> new SagaRetryBackoff(Duration.ofMinutes(2), Duration.ofMinutes(1)))
                .isInstanceOf(InvalidSagaRetryBackoffException.class);
        assertThatThrownBy(() -> new SagaRetryBackoff(null, Duration.ofMinutes(1)))
                .isInstanceOf(InvalidSagaRetryBackoffException.class);
    }
}
