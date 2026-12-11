package com.runiverse.running_session.presentation.running.kafka;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

// 사용자 변경({env}.user.changed, api-spec 14-2)의 본문 — 메인과 맞춘 snake_case 계약이라 이름을 바꾸지 않는다.
// changed_at은 로그용이라 읽지 않는다(순서 판단에 쓰지 않는다)
public record UserChangedMessage(
        @JsonProperty("schema_version") Integer schemaVersion,
        @JsonProperty("event_type") String eventType,
        @JsonProperty("user_id") UUID userId,
        @JsonProperty("deleted") Boolean deleted,
        @JsonProperty("profile") RoomConfirmedMessage.Profile profile   // deleted면 null
) {
}
