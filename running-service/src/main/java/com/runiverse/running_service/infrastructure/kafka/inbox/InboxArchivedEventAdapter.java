package com.runiverse.running_service.infrastructure.kafka.inbox;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

// 처리하지 못한 메시지를 보관 표에 남긴다 — Kafka 오류 처리기(KafkaConsumerConfig)가 러닝 결과 토픽을 넘기기 직전에 부른다.
// 처리 트랜잭션은 이미 롤백됐으니 새 트랜잭션으로 쓴다. 같은 위치를 다시 넘겨도(보관 뒤 오프셋 커밋 전에 죽은 경우) 한 줄이다
@Component
@RequiredArgsConstructor
public class InboxArchivedEventAdapter {

    private static final String INSERT_IF_ABSENT = """
            INSERT INTO inbox_archived_events (topic, kafka_partition, kafka_offset, message_key, payload, error,
                                               created_at)
            VALUES (:topic, :partition, :offset, :messageKey, :payload, :error, :now)
            ON CONFLICT (topic, kafka_partition, kafka_offset) DO NOTHING
            """;
    // message_key 칼럼 길이 — 넘으면 보관이 실패해 메시지가 계속 다시 온다
    private static final int MAX_KEY_LENGTH = 64;

    private final EntityManager entityManager;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void archive(ConsumerRecord<String, String> record, Throwable cause) {
        // 저장 시각은 JVM 타임존 기준이다 — SQL의 now()는 DB 세션 타임존이라 다른 행과 어긋난다
        entityManager.createNativeQuery(INSERT_IF_ABSENT)
                .setParameter("topic", record.topic())
                .setParameter("partition", record.partition())
                .setParameter("offset", record.offset())
                .setParameter("messageKey", truncate(record.key()))
                .setParameter("payload", record.value())
                .setParameter("error", cause.getClass().getName() + ": " + cause.getMessage())
                .setParameter("now", LocalDateTime.now())
                .executeUpdate();
    }

    private static String truncate(String key) {
        return key == null || key.length() <= MAX_KEY_LENGTH ? key : key.substring(0, MAX_KEY_LENGTH);
    }
}
