package com.runiverse.running_service.presentation.user.kafka;

import com.runiverse.running_service.presentation.running.kafka.ParticipantResultMessage;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.UUID;

// 탈퇴 정리 완료(api-spec 14-6) 본문 — 키 이름은 세션과 맞춘 계약(snake_case)이다
public record AccountCleanupCompletedMessage(
        @JsonProperty("schema_version") Integer schemaVersion,
        @JsonProperty("event_type") String eventType,
        @JsonProperty("saga_id") UUID sagaId,
        @JsonProperty("user_id") UUID userId,
        @JsonProperty("completed_at") OffsetDateTime completedAt,
        @JsonProperty("result") ParticipantResultMessage result   // 정산한 러닝이 없으면 null — 14-3에서 user_id를 뺀 모양
) {
}
