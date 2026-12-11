package com.runiverse.running_session.unit_test.infrastructure.persistence.scheduling;

import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;
import com.runiverse.running_session.infrastructure.persistence.scheduling.ScheduledJobJpaEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

public class ScheduledJobJpaEntityTest {

    @Test
    @DisplayName("예약은 아직 실행하지 않은 채로 만들어진다")
    void createdJobIsNotSent() {
        // given
        LocalDateTime executeAt = LocalDateTime.of(2026, 12, 5, 19, 0);

        // when
        ScheduledJobJpaEntity entity = ScheduledJobJpaEntity.create(ScheduledJobType.RUNNING_START, "125", executeAt);

        // then
        assertThat(entity.getJobType()).isEqualTo(ScheduledJobType.RUNNING_START);
        assertThat(entity.getTargetId()).isEqualTo("125");
        assertThat(entity.getExecuteAt()).isEqualTo(executeAt);
        assertThat(entity.isSent()).isFalse();
        assertThat(entity.getSentAt()).isNull();
    }
}
