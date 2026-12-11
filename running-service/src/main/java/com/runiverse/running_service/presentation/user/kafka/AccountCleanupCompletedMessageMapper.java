package com.runiverse.running_service.presentation.user.kafka;

import com.runiverse.running_service.application.running.common.ParticipantResult;
import com.runiverse.running_service.application.user.command.accountdeletion.CompleteAccountDeletionCommand;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.presentation.running.kafka.KafkaEventIds;
import com.runiverse.running_service.presentation.running.kafka.RunningRoomResultMessageMapper;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.Optional;

// 탈퇴 정리 완료(14-6)를 명령으로 바꾼다 — 형식만 보고, saga와의 짝은 핸들러가 본다.
// 결과(result)는 14-3과 같은 검사를 거친다(RunningRoomResultMessageMapper)
@Component
@RequiredArgsConstructor
public class AccountCleanupCompletedMessageMapper {

    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "ACCOUNT_CLEANUP_COMPLETED";

    private final JsonMapper jsonMapper;
    private final RunningRoomResultMessageMapper runningRoomResultMessageMapper;

    public CompleteAccountDeletionCommand toCommand(ConsumerRecord<String, String> record) {
        // 1. 이벤트 키
        String eventId = KafkaEventIds.of(record)
                .orElseThrow(() -> new InvalidAccountCleanupCompletedMessageException("헤더 id 없음 또는 형식 불일치"));
        // 2. 본문 — 모르는 버전 · 종류는 처리하지 않고 보관한다(14 공통 규칙)
        AccountCleanupCompletedMessage message = read(record);
        if (message.schemaVersion() == null || message.schemaVersion() != SCHEMA_VERSION) {
            throw new InvalidAccountCleanupCompletedMessageException("모르는 schema_version");
        }
        if (!EVENT_TYPE.equals(message.eventType())) {
            throw new InvalidAccountCleanupCompletedMessageException("모르는 event_type");
        }
        // 3. saga · 사용자 — 사용자는 Kafka key와 같아야 한다(같은 사용자의 메시지가 한 파티션으로 온다)
        if (message.sagaId() == null || message.userId() == null || message.completedAt() == null) {
            throw new InvalidAccountCleanupCompletedMessageException("필수 값 없음");
        }
        if (!message.userId().toString().equals(record.key())) {
            throw new InvalidAccountCleanupCompletedMessageException("user_id와 key 불일치");
        }
        UserId userId = new UserId(message.userId());
        // 4. 이 요청에서 정산한 결과 — 없으면 null
        Optional<ParticipantResult> result = Optional.ofNullable(message.result())
                .map(body -> runningRoomResultMessageMapper.toAccountDeletionResult(body, userId));
        return new CompleteAccountDeletionCommand(record.topic(), eventId, message.sagaId(), message.userId(),
                result, summary(message, result));
    }

    private AccountCleanupCompletedMessage read(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            throw new InvalidAccountCleanupCompletedMessageException("본문 없음");
        }
        try {
            AccountCleanupCompletedMessage message =
                    jsonMapper.readValue(record.value(), AccountCleanupCompletedMessage.class);
            if (message == null) {
                throw new InvalidAccountCleanupCompletedMessageException("본문 형식 불일치");
            }
            return message;
        } catch (JacksonException e) {
            throw new InvalidAccountCleanupCompletedMessageException("본문 형식 불일치", e);
        }
    }

    // inbox에는 본문 대신 요약을 남긴다 — 결과의 구간 배열 때문에 본문이 1 MB를 넘을 수 있다
    private String summary(AccountCleanupCompletedMessage message, Optional<ParticipantResult> result) {
        ObjectNode summary = jsonMapper.createObjectNode();
        summary.put("saga_id", message.sagaId().toString());
        summary.put("user_id", message.userId().toString());
        result.ifPresentOrElse(found -> {
            summary.put("running_room_id", found.runningRoomId().value());
            summary.put("running_player_id", found.runningPlayerId());
        }, () -> {
            summary.putNull("running_room_id");
            summary.putNull("running_player_id");
        });
        return jsonMapper.writeValueAsString(summary);
    }
}
