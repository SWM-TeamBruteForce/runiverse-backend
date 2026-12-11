package com.runiverse.running_session.unit_test.infrastructure.kafka;

import com.runiverse.running_session.domain.running.combo.RunningCombo;
import com.runiverse.running_session.domain.running.combo.vo.ComboPoint;
import com.runiverse.running_session.infrastructure.kafka.KafkaNamingProperties;
import com.runiverse.running_session.infrastructure.kafka.KafkaNamingProperties.Env;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventWriter;
import com.runiverse.running_session.infrastructure.kafka.outbox.RoomCombosOutboxAdapter;
import com.runiverse.running_session.support.ContractFixtures;
import com.runiverse.running_session.support.ContractFixtures.Fixture;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("방 콤보 아웃박스 어댑터 단위 테스트")
class RoomCombosOutboxAdapterTest {

    private static final Fixture COMBOS = ContractFixtures.load("running-room.result/room-combos");

    private static final long ROOM_ID = 125L;
    private static final UUID FIRST = UUID.fromString("01a0f2d4-6180-7000-8000-446655440000");
    private static final UUID SECOND = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");

    @Mock
    private EntityManager entityManager;

    private RoomCombosOutboxAdapter adapter;
    private TimeZone originalZone;

    @BeforeEach
    void setUp() {
        adapter = new RoomCombosOutboxAdapter(new OutboxEventWriter(entityManager, new KafkaNamingProperties(Env.TEST)));
        // 픽스처 시각이 +09:00이다 — 오프셋은 JVM 시간대를 따른다
        originalZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    }

    @AfterEach
    void tearDown() {
        TimeZone.setDefault(originalZone);
    }

    @Test
    @DisplayName("참가자 결과와 같은 토픽에 방 번호를 key로 쓴다 — 그 방의 마지막 결과 뒤에 간다")
    void writesToContractTopic() {
        // when
        adapter.publish(ROOM_ID, contractCombos());

        // then
        OutboxEventJpaEntity event = persisted();
        assertThat(event.getTopic()).isEqualTo("test." + COMBOS.topic());
        assertThat(event.getAggregateType()).isEqualTo(AggregateType.RUNNING_ROOM);
        assertThat(event.getAggregateId()).isEqualTo(COMBOS.key());
    }

    @Test
    @DisplayName("본문이 계약 픽스처와 같다 — 기록 없는 참가자의 경로는 키를 남긴 채 null이다")
    void payloadEqualsContract() throws Exception {
        // when
        adapter.publish(ROOM_ID, contractCombos());

        // then
        JSONAssert.assertEquals(COMBOS.valueJson(), payloadJson(), JSONCompareMode.STRICT);
    }

    @Test
    @DisplayName("콤보가 없는 방도 빈 배열로 보낸다 — 메인이 방의 마지막 이벤트를 받았음을 안다")
    void publishesEmptyCombos() throws Exception {
        // when
        adapter.publish(ROOM_ID, List.of());

        // then
        JSONAssert.assertEquals("""
                {"schema_version":1,"event_type":"ROOM_COMBOS","running_room_id":125,"combos":[]}
                """, payloadJson(), JSONCompareMode.STRICT);
    }

    // 픽스처(room-combos)와 같은 값 — 두 번째 구간은 둘 다 기록이 없다
    private static List<RunningCombo> contractCombos() {
        List<ComboPoint> route = List.of(
                new ComboPoint(38.5, -120.2), new ComboPoint(40.7, -120.95), new ComboPoint(43.252, -126.453));
        return List.of(
                RunningCombo.archive()
                        .runningRoomId(ROOM_ID).firstUserId(FIRST).secondUserId(SECOND)
                        .segmentNumber(1).comboCount(3)
                        .startAt(LocalDateTime.of(2026, 12, 1, 21, 5)).endAt(LocalDateTime.of(2026, 12, 1, 21, 11))
                        .firstRoute(route).secondRoute(route)
                        .build(),
                RunningCombo.archive()
                        .runningRoomId(ROOM_ID).firstUserId(FIRST).secondUserId(SECOND)
                        .segmentNumber(2).comboCount(2)
                        .startAt(LocalDateTime.of(2026, 12, 1, 21, 20)).endAt(LocalDateTime.of(2026, 12, 1, 21, 24))
                        .build());
    }

    private OutboxEventJpaEntity persisted() {
        ArgumentCaptor<OutboxEventJpaEntity> captor = ArgumentCaptor.forClass(OutboxEventJpaEntity.class);
        verify(entityManager).persist(captor.capture());
        return captor.getValue();
    }

    // 키 이름 · 모양 · null 키를 본다 — 실제 jsonb 직렬화와 CDC 발행은 E2E가 본다
    private String payloadJson() {
        return JsonMapper.builder().build().writeValueAsString(persisted().getPayload());
    }
}
