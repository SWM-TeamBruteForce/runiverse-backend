package com.runiverse.running_session.application.running.command.confirmroom;

import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

// 방 확정(14-1) — 시각은 앱 시간대(KST)로 바꾼 값이다. topic · eventId · payload는 inbox 기록용이다.
// occurredAt은 Kafka 레코드 시각(메인 커넥터가 이벤트를 처리한 때)이다 — 받기 지연을 잴 때만 쓴다. 없으면 null
public record ConfirmRunningRoomCommand(
        String topic,
        String eventId,
        Long runningRoomId,
        RunningRoomType roomType,
        LocalDateTime startAt,
        LocalDateTime matchingClosedAt,
        LocalDateTime forceFinishAt,
        Integer targetDistance,
        int maxPlayerCount,
        int leaveCooldownSeconds,
        int earlyFinishCooldownSeconds,
        List<Player> players,
        String payload,
        Instant occurredAt
) {

    public record Player(UUID userId, Long runningPlayerId, BigDecimal weightKg, String nickname,
                         String profileImageKey) {
    }
}
