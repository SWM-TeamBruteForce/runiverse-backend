package com.runiverse.running_session.presentation.running.kafka;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

// 탈퇴 정리 요청({env}.account-cleanup.requested, api-spec 14-5)의 본문 — 메인과 맞춘 snake_case 계약이라 이름을 바꾸지 않는다.
// requested_at은 로그용이라 읽지 않는다
public record AccountCleanupRequestedMessage(
        @JsonProperty("schema_version") Integer schemaVersion,
        @JsonProperty("event_type") String eventType,
        @JsonProperty("saga_id") UUID sagaId,
        @JsonProperty("user_id") UUID userId
) {
}
