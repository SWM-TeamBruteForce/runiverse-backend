package com.runiverse.running_session.presentation.running.kafka;

import com.runiverse.running_session.application.running.command.changeprofile.ChangePlayerProfileCommand;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.util.Optional;

// 사용자 변경 메시지를 검사해 Command로 옮긴다. 계약 위반은 ERROR를 남기고 빈 값을 돌려준다 — 건너뛰어도 다음 방 확정이
// 새 값을 싣고(14-2), 다시 받아도 계속 실패해 파티션이 멈추기 때문이다. 본문은 남기지 않고 위치만 남긴다(닉네임이 담긴다)
@Slf4j
@Component
@RequiredArgsConstructor
public class UserChangedMessageMapper {

    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "USER_CHANGED";

    private final JsonMapper jsonMapper;

    public Optional<ChangePlayerProfileCommand> toCommand(ConsumerRecord<String, String> record) {
        // 1. 이벤트 키
        Optional<String> eventId = KafkaEventIds.of(record);
        if (eventId.isEmpty()) {
            return skip("헤더 id 없음 또는 형식 불일치", record);
        }

        // 2. 본문
        if (record.value() == null) {
            return skip("본문 없음", record);
        }
        UserChangedMessage message;
        try {
            message = jsonMapper.readValue(record.value(), UserChangedMessage.class);
        } catch (JacksonException e) {
            log.error("[러닝] 사용자 변경 수신 건너뜀: 본문 형식 불일치 - topic={}, partition={}, offset={}, key={}",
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
        if (message.deleted() == null) {
            return skip("deleted 없음", record);
        }

        // 4. 탈퇴가 아니면 지금 프로필 전체가 온다
        boolean deleted = message.deleted();
        if (!deleted && (message.profile() == null || message.profile().nickname() == null)) {
            return skip("프로필 없음", record);
        }
        return Optional.of(new ChangePlayerProfileCommand(record.topic(), eventId.get(), message.userId(), deleted,
                deleted ? null : message.profile().nickname(),
                deleted ? null : message.profile().profileImageKey(), record.value()));
    }

    private static Optional<ChangePlayerProfileCommand> skip(String cause, ConsumerRecord<String, String> record) {
        log.error("[러닝] 사용자 변경 수신 건너뜀: {} - topic={}, partition={}, offset={}, key={}",
                cause, record.topic(), record.partition(), record.offset(), record.key());
        return Optional.empty();
    }
}
