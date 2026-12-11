package com.runiverse.running_service.presentation.running.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

// 이벤트 키 — Kafka 헤더 id(보내는 쪽 outbox_event_id). 없으면 중복을 거를 수 없어 받지 않는다.
// Spring 메시지 헤더의 id(자동 생성 UUID)와 겹치지 않게 Kafka 헤더를 직접 읽는다
public final class KafkaEventIds {

    private static final String EVENT_ID_HEADER = "id";
    private static final int MAX_EVENT_ID_LENGTH = 64;   // inbox_events.event_id

    private KafkaEventIds() {
    }

    public static Optional<String> of(ConsumerRecord<String, String> record) {
        Header header = record.headers().lastHeader(EVENT_ID_HEADER);
        if (header == null || header.value() == null || header.value().length == 0) {
            return Optional.empty();
        }
        String eventId = new String(header.value(), StandardCharsets.UTF_8);
        if (eventId.isBlank() || eventId.length() > MAX_EVENT_ID_LENGTH) {
            return Optional.empty();
        }
        return Optional.of(eventId);
    }
}
