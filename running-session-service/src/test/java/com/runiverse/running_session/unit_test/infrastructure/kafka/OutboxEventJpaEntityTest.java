package com.runiverse.running_session.unit_test.infrastructure.kafka;

import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

public class OutboxEventJpaEntityTest {

    @Test
    @DisplayName("아웃박스 행은 받은 id · 대상 · 토픽 · 본문을 그대로 담는다")
    void createKeepsGivenValues() {
        // given
        UUID id = UUID.randomUUID();
        Map<String, Object> payload = Map.of("schema_version", 1, "event_type", "PLAYER_RESULT");

        // when
        OutboxEventJpaEntity entity = OutboxEventJpaEntity.create(id, AggregateType.RUNNING_ROOM, "125",
                "test.running-room.result", payload);

        // then -> id가 Kafka 헤더 id, aggregate_id가 key가 된다
        assertThat(entity.getOutboxEventId()).isEqualTo(id);
        assertThat(entity.getAggregateType()).isEqualTo(AggregateType.RUNNING_ROOM);
        assertThat(entity.getAggregateId()).isEqualTo("125");
        assertThat(entity.getTopic()).isEqualTo("test.running-room.result");
        assertThat(entity.getPayload()).isEqualTo(payload);
    }
}
