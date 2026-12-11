package com.runiverse.running_session.presentation.running.kafka;

import com.runiverse.running_session.application.running.command.accountcleanup.CleanUpAccountCommand;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

// 탈퇴 정리 요청을 검사해 Command로 옮긴다. 계약 위반은 ERROR를 남기고 빈 값을 돌려준다 — 다시 받아도 계속 실패해
// 파티션이 멈추고, 메인이 같은 saga로 다시 보내므로 건너뛴 요청이 영영 빠지지 않는다(D-89)
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountCleanupRequestedMessageMapper {

    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "ACCOUNT_CLEANUP_REQUESTED";

    private final JsonMapper jsonMapper;

    public Optional<CleanUpAccountCommand> toCommand(ConsumerRecord<String, String> record) {
        // 1. 이벤트 키
        Optional<String> eventId = KafkaEventIds.of(record);
        if (eventId.isEmpty()) {
            return skip("헤더 id 없음 또는 형식 불일치", record);
        }

        // 2. 본문
        if (record.value() == null) {
            return skip("본문 없음", record);
        }
        AccountCleanupRequestedMessage message;
        try {
            message = jsonMapper.readValue(record.value(), AccountCleanupRequestedMessage.class);
        } catch (JacksonException e) {
            log.error("[러닝] 탈퇴 정리 요청 수신 건너뜀: 본문 형식 불일치 - topic={}, partition={}, offset={}, key={}",
                    record.topic(), record.partition(), record.offset(), record.key(), e);
            return Optional.empty();
        }
        if (message == null || !Integer.valueOf(SCHEMA_VERSION).equals(message.schemaVersion())
                || !EVENT_TYPE.equals(message.eventType())) {
            return skip("모르는 schema_version 또는 event_type", record);
        }

        // 3. 대상 — 본문의 사용자와 Kafka key가 같아야 한다
        if (message.userId() == null || !message.userId().toString().equals(record.key())) {
            return skip("사용자 ID 없음 또는 key 불일치", record);
        }
        if (message.sagaId() == null) {
            return skip("saga_id 없음", record);
        }
        return Optional.of(new CleanUpAccountCommand(record.topic(), eventId.get(), message.sagaId(),
                message.userId(), record.value()));
    }

    private static Optional<CleanUpAccountCommand> skip(String cause, ConsumerRecord<String, String> record) {
        log.error("[러닝] 탈퇴 정리 요청 수신 건너뜀: {} - topic={}, partition={}, offset={}, key={}",
                cause, record.topic(), record.partition(), record.offset(), record.key());
        return Optional.empty();
    }
}
