package com.runiverse.running_session.unit_test.infrastructure.persistence.running;

import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.infrastructure.persistence.running.RunningRoomJpaEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

public class RunningRoomJpaEntityTest {

    @Test
    @DisplayName("확정된 방은 메인 번호 그대로 확정 상태로 만들어진다")
    void confirmedRoomKeepsMainIdAndStartsMatched() {
        // given
        LocalDateTime startAt = LocalDateTime.of(2026, 12, 5, 19, 0);

        // when
        RunningRoomJpaEntity entity = RunningRoomJpaEntity.confirmed(125L, RunningRoomType.MATCH, startAt,
                startAt.minusMinutes(10), startAt.plusHours(6), 5000, 4, 3, 1200, 1200);

        // then -> 세션은 방 번호를 새로 매기지 않는다
        assertThat(entity.getRunningRoomId()).isEqualTo(125L);
        assertThat(entity.getType()).isEqualTo(RunningRoomType.MATCH);
        assertThat(entity.getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
        assertThat(entity.getStartAt()).isEqualTo(startAt);
        assertThat(entity.getMatchingClosedAt()).isEqualTo(startAt.minusMinutes(10));
        assertThat(entity.getForceFinishAt()).isEqualTo(startAt.plusHours(6));
        assertThat(entity.getCloseAt()).isNull();
        assertThat(entity.getTargetDistance()).isEqualTo(5000);
        assertThat(entity.getMaxPlayerCount()).isEqualTo(4);
        assertThat(entity.getCurrentPlayerCount()).isEqualTo(3);
        assertThat(entity.getLeaveCooldownSeconds()).isEqualTo(1200);
        assertThat(entity.getEarlyFinishCooldownSeconds()).isEqualTo(1200);
    }

    @Test
    @DisplayName("솔로 방은 마감 · 강제 종료 시각과 목표 거리 없이 만들어진다")
    void confirmedSoloRoomHasNoMatchingTimes() {
        // given
        LocalDateTime startAt = LocalDateTime.of(2026, 12, 5, 19, 0);

        // when
        RunningRoomJpaEntity entity = RunningRoomJpaEntity.confirmed(126L, RunningRoomType.SOLO, startAt,
                null, null, null, 1, 1, 1200, 1200);

        // then
        assertThat(entity.getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
        assertThat(entity.getMatchingClosedAt()).isNull();
        assertThat(entity.getForceFinishAt()).isNull();
        assertThat(entity.getTargetDistance()).isNull();
    }
}
