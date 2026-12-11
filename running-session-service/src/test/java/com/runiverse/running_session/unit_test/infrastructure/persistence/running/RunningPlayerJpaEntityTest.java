package com.runiverse.running_session.unit_test.infrastructure.persistence.running;

import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.infrastructure.persistence.running.RunningPlayerJpaEntity;
import com.runiverse.running_session.infrastructure.persistence.running.RunningRoomJpaEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class RunningPlayerJpaEntityTest {

    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 5, 19, 0);

    private RunningRoomJpaEntity room() {
        return RunningRoomJpaEntity.confirmed(125L, RunningRoomType.MATCH, START_AT,
                START_AT.minusMinutes(10), START_AT.plusHours(6), 5000, 4, 1, 1200, 1200);
    }

    @Test
    @DisplayName("확정된 참가는 메인 번호 그대로 프로필 사본과 함께 JOINED로 만들어진다")
    void joinedPlayerKeepsMainIdAndProfileCopy() {
        // given
        RunningRoomJpaEntity room = room();
        UUID userId = UUID.randomUUID();

        // when
        RunningPlayerJpaEntity entity = RunningPlayerJpaEntity.joined(301L, room, userId,
                "완두콩", "profiles/" + userId + "/a.jpg", new BigDecimal("68.5"));

        // then -> 끝나기 전이라 끝난 이유 · 끝난 시각 · 쿨다운이 없다
        assertThat(entity.getRunningPlayerId()).isEqualTo(301L);
        assertThat(entity.getRoom()).isSameAs(room);
        assertThat(entity.getUserId()).isEqualTo(userId);
        assertThat(entity.getStatus()).isEqualTo(RunningPlayerStatus.JOINED);
        assertThat(entity.getNickname()).isEqualTo("완두콩");
        assertThat(entity.getProfileImageKey()).isEqualTo("profiles/" + userId + "/a.jpg");
        assertThat(entity.getWeightKg()).isEqualByComparingTo("68.5");
        assertThat(entity.getEndReason()).isNull();
        assertThat(entity.getDeletedAt()).isNull();
        assertThat(entity.getCooldownUntil()).isNull();
    }

    @Test
    @DisplayName("프로필을 바꾸면 닉네임 · 사진 key만 바뀌고 몸무게는 그대로다")
    void changeProfileKeepsWeight() {
        // given
        RunningPlayerJpaEntity entity = RunningPlayerJpaEntity.joined(301L, room(), UUID.randomUUID(),
                "완두콩", "profiles/old.jpg", new BigDecimal("68.5"));

        // when
        entity.changeProfile("새닉네임", null);

        // then -> 확정 뒤 바꾼 몸무게는 그 러닝에 들어가지 않는다(D-97)
        assertThat(entity.getNickname()).isEqualTo("새닉네임");
        assertThat(entity.getProfileImageKey()).isNull();
        assertThat(entity.getWeightKg()).isEqualByComparingTo("68.5");
    }
}
