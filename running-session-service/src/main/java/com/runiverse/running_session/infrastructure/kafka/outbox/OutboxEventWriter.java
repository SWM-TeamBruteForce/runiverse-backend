package com.runiverse.running_session.infrastructure.kafka.outbox;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_session.infrastructure.kafka.KafkaNamingProperties;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Map;

// 아웃박스에 한 줄 쓰는 공통 길 — 이벤트마다 업무 이름 포트의 어댑터가 본문을 만들고 이것을 부른다. 메인과 같다.
// 부르는 트랜잭션과 함께 커밋된다. Kafka로 보내는 것은 러닝 DB 커넥터(Debezium)다(topic 열로 보낸다)
@Component
@RequiredArgsConstructor
public class OutboxEventWriter {

    private final EntityManager entityManager;
    private final KafkaNamingProperties kafkaNamingProperties;

    // name은 환경 접두어를 뺀 토픽 이름(running-room.result). 이벤트 ID(UUIDv7)는 Kafka 헤더 id가 되어
    // 받는 쪽 inbox가 같은 이벤트를 거르는 키다. aggregateId는 Kafka key — 같은 대상의 이벤트는 같은 파티션으로 간다
    public void write(AggregateType aggregateType, String aggregateId, String name, Map<String, Object> payload) {
        entityManager.persist(OutboxEventJpaEntity.create(UuidCreator.getTimeOrderedEpoch(), aggregateType,
                aggregateId, kafkaNamingProperties.topic(name), payload));
    }

    // 본문의 시각 — 저장 시각은 앱 시간대(KST) 값이라 그 시간대로 오프셋(+09:00)을 붙인다. 초 아래는 버린다.
    // ISO 형식은 초가 0이어도 :00을 쓴다(OffsetDateTime.toString은 생략한다). null이면 null
    public static String offsetTime(LocalDateTime time) {
        if (time == null) {
            return null;
        }
        return time.truncatedTo(ChronoUnit.SECONDS)
                .atZone(ZoneId.systemDefault())
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
