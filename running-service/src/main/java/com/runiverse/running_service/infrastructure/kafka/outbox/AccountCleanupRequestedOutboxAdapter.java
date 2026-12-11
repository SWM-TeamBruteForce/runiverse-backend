package com.runiverse.running_service.infrastructure.kafka.outbox;

import com.runiverse.running_service.application.user.port.out.PublishAccountCleanupRequestedPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

// 탈퇴 정리 요청을 아웃박스에 쓴다 — 본문은 api-spec 14-5(snake_case), 세션과 맞춘 계약이라 이름을 바꾸지 않는다.
// key는 user_id라 같은 사용자의 정리 요청 · 사용자 변경(14-2)이 같은 파티션 순서를 따른다
@Component
@RequiredArgsConstructor
public class AccountCleanupRequestedOutboxAdapter implements PublishAccountCleanupRequestedPort {

    static final String TOPIC = "account-cleanup.requested";
    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "ACCOUNT_CLEANUP_REQUESTED";

    private final OutboxEventWriter outboxEventWriter;

    @Override
    public void publish(UUID sagaId, UserId userId, LocalDateTime requestedAt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schema_version", SCHEMA_VERSION);
        payload.put("event_type", EVENT_TYPE);
        payload.put("saga_id", sagaId.toString());
        payload.put("user_id", userId.value().toString());
        payload.put("requested_at", OutboxEventWriter.offsetTime(requestedAt));
        outboxEventWriter.write(AggregateType.USER, userId.value().toString(), TOPIC, payload);
    }
}
