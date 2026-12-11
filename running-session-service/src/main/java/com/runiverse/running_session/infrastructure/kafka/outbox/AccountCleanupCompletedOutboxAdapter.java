package com.runiverse.running_session.infrastructure.kafka.outbox;

import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishAccountCleanupCompletedPort;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

// 탈퇴 정리 완료(api-spec 14-6) — 키는 사용자라 같은 사용자의 앞선 정리 완료가 먼저 닿는다(D-93).
// result는 참가자 결과(14-3)에서 schema_version · event_type · user_id를 뺀 모양이고 크기 상한도 같다
@Component
@RequiredArgsConstructor
public class AccountCleanupCompletedOutboxAdapter implements PublishAccountCleanupCompletedPort {

    static final String TOPIC = "account-cleanup.completed";
    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "ACCOUNT_CLEANUP_COMPLETED";

    private final OutboxEventWriter outboxEventWriter;
    private final ParticipantResultOutboxAdapter participantResultOutboxAdapter;

    @Override
    public void publish(UUID sagaId, UUID userId, Optional<ParticipantResult> result) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schema_version", SCHEMA_VERSION);
        payload.put("event_type", EVENT_TYPE);
        payload.put("saga_id", sagaId.toString());
        payload.put("user_id", userId.toString());
        payload.put("completed_at", OutboxEventWriter.offsetTime(LocalDateTime.now()));
        // 정산할 것이 없었으면 null — 키는 빼지 않는다
        payload.put("result", result.map(AccountCleanupCompletedOutboxAdapter::result).orElse(null));

        result.ifPresent(settled -> participantResultOutboxAdapter.checkSize(
                payload, settled.room().getRunningRoomId().value(), settled.player()));
        outboxEventWriter.write(AggregateType.USER, userId.toString(), TOPIC, payload);
    }

    private static Map<String, Object> result(ParticipantResult result) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("running_room_id", result.room().getRunningRoomId().value());
        body.putAll(ParticipantResultOutboxAdapter.resultFields(result));
        return body;
    }
}
