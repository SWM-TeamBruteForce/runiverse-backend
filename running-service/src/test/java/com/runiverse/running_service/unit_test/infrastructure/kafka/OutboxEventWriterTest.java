package com.runiverse.running_service.unit_test.infrastructure.kafka;

import com.runiverse.running_service.infrastructure.kafka.KafkaNamingProperties;
import com.runiverse.running_service.infrastructure.kafka.KafkaNamingProperties.Env;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventWriter;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("아웃박스 공통 쓰기 단위 테스트")
class OutboxEventWriterTest {

    @Mock
    private EntityManager entityManager;

    private OutboxEventWriter writer;
    private TimeZone originalZone;

    @BeforeEach
    void setUp() {
        writer = new OutboxEventWriter(entityManager, new KafkaNamingProperties(Env.TEST));
        originalZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    }

    @AfterEach
    void tearDown() {
        TimeZone.setDefault(originalZone);
    }

    @Test
    @DisplayName("환경 접두어를 붙인 토픽 · 대상 ID(key) · 본문을 한 줄로 넣고, 이벤트 ID는 UUIDv7이다")
    void writesRow() {
        // given
        Map<String, Object> payload = Map.of("running_room_id", 125);

        // when
        writer.write(AggregateType.RECORD_CARD, "125", "record-card.music.requested", payload);

        // then
        ArgumentCaptor<OutboxEventJpaEntity> captor = ArgumentCaptor.forClass(OutboxEventJpaEntity.class);
        verify(entityManager).persist(captor.capture());
        OutboxEventJpaEntity event = captor.getValue();
        assertThat(event.getTopic()).isEqualTo("test.record-card.music.requested");
        assertThat(event.getAggregateType()).isEqualTo(AggregateType.RECORD_CARD);
        assertThat(event.getAggregateId()).isEqualTo("125");
        assertThat(event.getPayload()).isEqualTo(payload);
        assertThat(event.getOutboxEventId().version()).isEqualTo(7);
    }

    @Test
    @DisplayName("쓸 때마다 이벤트 ID가 새로 생긴다 — 받는 쪽 inbox가 서로 다른 이벤트로 본다")
    void newIdPerWrite() {
        // when
        writer.write(AggregateType.RECORD_CARD, "1", "record-card.music.requested", Map.of());
        writer.write(AggregateType.RECORD_CARD, "1", "record-card.music.requested", Map.of());

        // then
        ArgumentCaptor<OutboxEventJpaEntity> captor = ArgumentCaptor.forClass(OutboxEventJpaEntity.class);
        verify(entityManager, times(2)).persist(captor.capture());
        List<OutboxEventJpaEntity> events = captor.getAllValues();
        assertThat(events.get(0).getOutboxEventId()).isNotEqualTo(events.get(1).getOutboxEventId());
    }

    @Test
    @DisplayName("본문 시각은 앱 시간대 오프셋을 붙이고 초 아래를 버린다 — 초가 0이어도 :00을 쓴다")
    void offsetTime() {
        assertThat(OutboxEventWriter.offsetTime(LocalDateTime.of(2026, 12, 5, 19, 0, 0, 999_000_000)))
                .isEqualTo("2026-12-05T19:00:00+09:00");
        assertThat(OutboxEventWriter.offsetTime(null)).isNull();
    }
}
