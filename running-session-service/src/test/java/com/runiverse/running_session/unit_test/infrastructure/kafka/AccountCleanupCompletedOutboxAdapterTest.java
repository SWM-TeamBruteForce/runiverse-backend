package com.runiverse.running_session.unit_test.infrastructure.kafka;

import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.infrastructure.kafka.KafkaNamingProperties.Env;
import com.runiverse.running_session.infrastructure.kafka.KafkaNamingProperties;
import com.runiverse.running_session.infrastructure.kafka.outbox.AccountCleanupCompletedOutboxAdapter;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventWriter;
import com.runiverse.running_session.infrastructure.kafka.outbox.ParticipantResultOutboxAdapter;
import com.runiverse.running_session.infrastructure.kafka.outbox.ParticipantResultProperties;
import com.runiverse.running_session.support.ContractFixtures.Fixture;
import com.runiverse.running_session.support.ContractFixtures;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import org.springframework.util.unit.DataSize;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 정리 완료 아웃박스 어댑터 단위 테스트")
class AccountCleanupCompletedOutboxAdapterTest {

    private static final Fixture SETTLED = ContractFixtures.load("account-cleanup.completed/settled");
    private static final Fixture NO_RESULT = ContractFixtures.load("account-cleanup.completed/no-result");

    private static final UUID SAGA = UUID.fromString("01a0f2d5-0000-7000-8000-000000000d01");
    private static final UUID USER = UUID.fromString("01a0f2d4-6180-7000-8000-446655440000");
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 1, 21, 0);
    private static final LocalDateTime SETTLED_AT = LocalDateTime.of(2026, 12, 1, 21, 30, 4);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Mock
    private EntityManager entityManager;

    private TimeZone originalZone;

    @BeforeEach
    void setUp() {
        // 픽스처 시각이 +09:00이다 — 오프셋은 JVM 시간대를 따른다
        originalZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    }

    @AfterEach
    void tearDown() {
        TimeZone.setDefault(originalZone);
    }

    @Test
    @DisplayName("계약 픽스처의 토픽에 사용자 번호를 key로 쓴다 — 같은 사용자의 앞선 정리 완료가 먼저 닿는다")
    void writesToContractTopic() {
        // when
        adapter(DataSize.ofMegabytes(7)).publish(SAGA, USER, Optional.empty());

        // then
        OutboxEventJpaEntity event = persisted();
        assertThat(event.getTopic()).isEqualTo("test." + NO_RESULT.topic());
        assertThat(event.getAggregateType()).isEqualTo(AggregateType.USER);
        assertThat(event.getAggregateId()).isEqualTo(NO_RESULT.key());
    }

    @Test
    @DisplayName("정산한 결과가 있으면 본문이 계약 픽스처와 같다 — result는 참가자 결과에서 사용자 · 종류를 뺀 모양이다")
    void settledPayloadEqualsContract() throws Exception {
        // given -> 짧게 뛰다 탈퇴했다. 혼자 남은 방이라 제재가 없고 방은 열린 채다
        PlayerDraft settled = new PlayerDraft(301L, USER, RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY, null, null,
                null, RunningPlayerEndReason.ACCOUNT_DELETION, null, SETTLED_AT);
        RunningRoom room = room(settled);

        // when
        adapter(DataSize.ofMegabytes(7)).publish(SAGA, USER,
                Optional.of(new ParticipantResult(room, room.getPlayers().getFirst(), Optional.empty())));

        // then
        assertPayloadEquals(SETTLED);
    }

    @Test
    @DisplayName("정산할 것이 없었으면 result가 null이다 — 키는 빼지 않는다")
    void noResultPayloadEqualsContract() throws Exception {
        // when
        adapter(DataSize.ofMegabytes(7)).publish(SAGA, USER, Optional.empty());

        // then
        assertPayloadEquals(NO_RESULT);
    }

    @Test
    @DisplayName("결과가 크기 상한을 넘으면 쓰지 않고 실패시킨다 — 참가자 결과와 같은 상한이다")
    void rejectsOversizedPayload() {
        // given
        PlayerDraft settled = new PlayerDraft(301L, USER, RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY, null, null,
                null, RunningPlayerEndReason.ACCOUNT_DELETION, null, SETTLED_AT);
        RunningRoom room = room(settled);
        AccountCleanupCompletedOutboxAdapter adapter = adapter(DataSize.ofBytes(64));

        // when & then
        assertThatThrownBy(() -> adapter.publish(SAGA, USER,
                Optional.of(new ParticipantResult(room, room.getPlayers().getFirst(), Optional.empty()))))
                .isInstanceOf(IllegalStateException.class);
        verify(entityManager, never()).persist(any());
    }

    // 정리 시각은 쓰는 순간의 값이다 — 형식(+09:00, 초 단위)만 보고 픽스처 값으로 바꿔 나머지를 견준다
    private void assertPayloadEquals(Fixture fixture) throws Exception {
        ObjectNode payload = (ObjectNode) JSON.readTree(JSON.writeValueAsString(persisted().getPayload()));
        String completedAt = payload.get("completed_at").asString();
        assertThat(completedAt).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\+09:00");
        assertThat(OffsetDateTime.parse(completedAt)).isNotNull();
        payload.put("completed_at", fixture.value().get("completed_at").asString());
        JSONAssert.assertEquals(fixture.valueJson(), JSON.writeValueAsString(payload), JSONCompareMode.STRICT);
    }

    private AccountCleanupCompletedOutboxAdapter adapter(DataSize limit) {
        OutboxEventWriter writer = new OutboxEventWriter(entityManager, new KafkaNamingProperties(Env.TEST));
        return new AccountCleanupCompletedOutboxAdapter(writer, new ParticipantResultOutboxAdapter(writer,
                new ParticipantResultProperties(limit), JSON, new SimpleMeterRegistry()));
    }

    private OutboxEventJpaEntity persisted() {
        ArgumentCaptor<OutboxEventJpaEntity> captor = ArgumentCaptor.forClass(OutboxEventJpaEntity.class);
        verify(entityManager).persist(captor.capture());
        return captor.getValue();
    }

    private static RunningRoom room(PlayerDraft player) {
        return RunningRoom.builder()
                .runningRoomId(125L)
                .type(RunningRoomType.MATCH)
                .status(RunningRoomStatus.STARTED)
                .startAt(START_AT)
                .matchingClosedAt(START_AT.minusMinutes(10))
                .forceFinishAt(START_AT.plusHours(6))
                .targetDistance(5_000)
                .currentPlayerCount(1)
                .maxPlayerCount(4)
                .leaveCooldownSeconds(1_200)
                .earlyFinishCooldownSeconds(1_200)
                .players(List.of(player))
                .build();
    }
}
