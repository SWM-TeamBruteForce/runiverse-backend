package com.runiverse.running_session.unit_test.common.domain;

import com.runiverse.running_session.domain.common.exception.InvalidRunningRecordIdException;
import com.runiverse.running_session.domain.common.vo.RunningRecordId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class RunningRecordIdTest {

    @Test
    @DisplayName("1 이상이면 만들어진다")
    void positiveIdSuccess() {
        // when & then -> 새 엔진 기록은 1,000,000부터지만(D-90) VO는 번호 범위를 따지지 않는다
        assertThat(new RunningRecordId(1L).value()).isEqualTo(1L);
        assertThat(new RunningRecordId(1_000_000L).value()).isEqualTo(1_000_000L);
    }

    @Test
    @DisplayName("없거나 1 미만이면 예외가 발생한다")
    void invalidIdFails() {
        // when & then
        assertThatThrownBy(() -> new RunningRecordId(null))
                .isInstanceOf(InvalidRunningRecordIdException.class);
        assertThatThrownBy(() -> new RunningRecordId(0L))
                .isInstanceOf(InvalidRunningRecordIdException.class);
    }
}
