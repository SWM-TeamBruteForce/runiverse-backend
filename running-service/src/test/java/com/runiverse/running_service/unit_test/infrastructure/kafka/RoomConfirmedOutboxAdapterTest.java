package com.runiverse.running_service.unit_test.infrastructure.kafka;

import com.runiverse.running_service.application.running.port.out.RoomConfirmed;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_service.infrastructure.kafka.KafkaNamingProperties;
import com.runiverse.running_service.infrastructure.kafka.KafkaNamingProperties.Env;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventWriter;
import com.runiverse.running_service.infrastructure.kafka.outbox.RoomConfirmedOutboxAdapter;
import com.runiverse.running_service.support.ContractFixtures;
import com.runiverse.running_service.support.ContractFixtures.Fixture;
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

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("방 확정 아웃박스 어댑터 단위 테스트")
class RoomConfirmedOutboxAdapterTest {

    private static final Fixture MATCH = ContractFixtures.load("running-room.confirmed/match");
    private static final Fixture SOLO = ContractFixtures.load("running-room.confirmed/solo");

    private static final UUID USER_ID = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");
    private static final String PROFILE_IMAGE_KEY =
            "profiles/01a0f2d4-6180-7000-8000-446655440015/01a0f2d5-2b3c-7000-8000-000000000a01.jpg";
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 5, 19, 0);

    @Mock
    private EntityManager entityManager;

    private RoomConfirmedOutboxAdapter adapter;
    private TimeZone originalZone;

    @BeforeEach
    void setUp() {
        adapter = new RoomConfirmedOutboxAdapter(
                new OutboxEventWriter(entityManager, new KafkaNamingProperties(Env.TEST)));
        // 픽스처 시각이 +09:00이다 — 오프셋은 JVM 시간대를 따른다
        originalZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    }

    @AfterEach
    void tearDown() {
        TimeZone.setDefault(originalZone);
    }

    @Test
    @DisplayName("계약 픽스처의 토픽에 방 번호를 key로 쓴다")
    void writesToContractTopic() {
        // when
        adapter.publishConfirmed(matchRoom());

        // then
        OutboxEventJpaEntity event = persisted();
        assertThat(event.getTopic()).isEqualTo("test." + MATCH.topic());
        assertThat(event.getAggregateType()).isEqualTo(AggregateType.RUNNING_ROOM);
        assertThat(event.getAggregateId()).isEqualTo(MATCH.key());
    }

    @Test
    @DisplayName("매칭 방 본문이 계약 픽스처와 같다 — 키가 더 있거나 빠져도 실패한다")
    void matchPayloadEqualsContract() throws Exception {
        // when
        adapter.publishConfirmed(matchRoom());

        // then
        JSONAssert.assertEquals(MATCH.valueJson(), payloadJson(), JSONCompareMode.STRICT);
    }

    @Test
    @DisplayName("혼자 달리기 본문이 계약 픽스처와 같다 — null 칸과 없는 사진은 키를 남기고 null로 싣는다")
    void soloPayloadEqualsContract() throws Exception {
        // given
        RoomConfirmed solo = new RoomConfirmed(new RunningRoomId(126L), RunningRoomType.SOLO, START_AT,
                null, null, null, 1, Duration.ofMinutes(20), Duration.ofMinutes(20),
                List.of(player(302L, null)));

        // when
        adapter.publishConfirmed(solo);

        // then
        JSONAssert.assertEquals(SOLO.valueJson(), payloadJson(), JSONCompareMode.STRICT);
    }

    @Test
    @DisplayName("이탈 쿨다운과 조기 종료 쿨다운을 각자의 칸에 초로 싣는다")
    void cooldownsGoToTheirOwnKeys() {
        // given — 픽스처는 두 값이 같아 서로 바뀌어도 모른다
        RoomConfirmed room = new RoomConfirmed(new RunningRoomId(125L), RunningRoomType.MATCH, START_AT,
                START_AT.minusMinutes(10), START_AT.plusHours(6), 5_000, 4,
                Duration.ofMinutes(20), Duration.ofMinutes(30), List.of(player(301L, PROFILE_IMAGE_KEY)));

        // when
        adapter.publishConfirmed(room);

        // then
        assertThat(persisted().getPayload().get("cooldowns"))
                .isEqualTo(Map.of("leave_seconds", 1_200L, "early_finish_seconds", 1_800L));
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

    private static RoomConfirmed matchRoom() {
        return new RoomConfirmed(new RunningRoomId(125L), RunningRoomType.MATCH, START_AT,
                START_AT.minusMinutes(10), START_AT.plusHours(6), 5_000, 4,
                Duration.ofMinutes(20), Duration.ofMinutes(20), List.of(player(301L, PROFILE_IMAGE_KEY)));
    }

    private static RoomConfirmed.Player player(long runningPlayerId, String profileImageKey) {
        return new RoomConfirmed.Player(new UserId(USER_ID), new RunningPlayerId(runningPlayerId),
                new BigDecimal("68.5"), "완두콩", profileImageKey);
    }
}
