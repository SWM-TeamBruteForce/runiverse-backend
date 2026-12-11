package com.runiverse.running_session.presentation.running.kafka;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// 방 확정({env}.running-room.confirmed, api-spec 14-1)의 본문 — 메인과 맞춘 snake_case 계약이라 이름을 바꾸지 않는다.
// 필수 값이 빠졌는지는 RoomConfirmedMessageMapper가 본다(그래서 숫자도 감싼 타입이다)
public record RoomConfirmedMessage(
        @JsonProperty("schema_version") Integer schemaVersion,
        @JsonProperty("event_type") String eventType,
        @JsonProperty("running_room_id") Long runningRoomId,
        @JsonProperty("room_type") String roomType,
        @JsonProperty("start_at") OffsetDateTime startAt,
        @JsonProperty("matching_closed_at") OffsetDateTime matchingClosedAt,   // SOLO는 null
        @JsonProperty("force_finish_at") OffsetDateTime forceFinishAt,         // SOLO는 null
        @JsonProperty("target_distance") Integer targetDistance,              // 목표 없는 SOLO는 null
        @JsonProperty("max_player_count") Integer maxPlayerCount,
        @JsonProperty("cooldowns") Cooldowns cooldowns,
        @JsonProperty("players") List<Player> players
) {

    public record Cooldowns(
            @JsonProperty("leave_seconds") Integer leaveSeconds,
            @JsonProperty("early_finish_seconds") Integer earlyFinishSeconds
    ) {
    }

    public record Player(
            @JsonProperty("user_id") UUID userId,
            @JsonProperty("running_player_id") Long runningPlayerId,
            @JsonProperty("weight_kg") BigDecimal weightKg,
            @JsonProperty("profile") Profile profile
    ) {
    }

    public record Profile(
            @JsonProperty("nickname") String nickname,
            @JsonProperty("profile_image_key") String profileImageKey   // 사진이 없으면 null
    ) {
    }
}
