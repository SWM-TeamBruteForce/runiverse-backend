package com.runiverse.running_session.unit_test.infrastructure.kafka;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.running.port.out.CreatedRunningRecord;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.ParticipantResult.FinalizedRecord;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.record.RunningRecord;
import com.runiverse.running_session.domain.running.record.RunningRecord.SegmentDraft;
import com.runiverse.running_session.domain.running.record.RunningRecord.SplitDraft;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.infrastructure.kafka.KafkaNamingProperties;
import com.runiverse.running_session.infrastructure.kafka.KafkaNamingProperties.Env;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventWriter;
import com.runiverse.running_session.infrastructure.kafka.outbox.ParticipantResultOutboxAdapter;
import com.runiverse.running_session.infrastructure.kafka.outbox.ParticipantResultProperties;
import com.runiverse.running_session.support.ContractFixtures;
import com.runiverse.running_session.support.ContractFixtures.Fixture;
import com.runiverse.running_session.support.LogCapture;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("참가자 결과 아웃박스 어댑터 단위 테스트")
class ParticipantResultOutboxAdapterTest {

    private static final Fixture RESULT = ContractFixtures.load("running-room.result/participant-result");
    private static final Fixture NO_RECORD = ContractFixtures.load("running-room.result/participant-result-no-record");

    private static final long ROOM_ID = 125L;
    private static final UUID RUNNER = UUID.fromString("01a0f2d4-6180-7000-8000-446655440000");
    private static final UUID NO_SHOW = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 1, 21, 0);
    private static final LocalDateTime FINALIZED_AT = LocalDateTime.of(2026, 12, 1, 21, 42, 10);
    private static final DataSize LIMIT = DataSize.ofMegabytes(7);

    @Mock
    private EntityManager entityManager;

    private SimpleMeterRegistry meterRegistry;
    private TimeZone originalZone;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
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
        adapter(LIMIT).publish(completedWithRecord());

        // then
        OutboxEventJpaEntity event = persisted();
        assertThat(event.getTopic()).isEqualTo("test." + RESULT.topic());
        assertThat(event.getAggregateType()).isEqualTo(AggregateType.RUNNING_ROOM);
        assertThat(event.getAggregateId()).isEqualTo(RESULT.key());
    }

    @Test
    @DisplayName("기록이 있는 본문이 계약 픽스처와 같다 — 기록 · 조각 번호는 저장이 매긴 값, 구간은 필드별 배열이다")
    void resultPayloadEqualsContract() throws Exception {
        // when
        adapter(LIMIT).publish(completedWithRecord());

        // then
        JSONAssert.assertEquals(RESULT.valueJson(), payloadJson(), JSONCompareMode.STRICT);
    }

    @Test
    @DisplayName("기록이 없는 본문이 계약 픽스처와 같다 — record는 null, 열린 방은 IN_PROGRESS · closed_at null")
    void noRecordPayloadEqualsContract() throws Exception {
        // given - 노쇼 · 페널티 쿨다운, 방은 아직 STARTED다
        PlayerDraft noShow = new PlayerDraft(302L, NO_SHOW, RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null,
                null, RunningPlayerEndReason.NO_SHOW, LocalDateTime.of(2026, 12, 1, 21, 20), FINALIZED_AT);
        RunningRoom room = room(RunningRoomStatus.STARTED, null, noShow);

        // when
        adapter(LIMIT).publish(new ParticipantResult(room, room.getPlayers().getFirst(), Optional.empty()));

        // then
        JSONAssert.assertEquals(NO_RECORD.valueJson(), payloadJson(), JSONCompareMode.STRICT);
    }

    @Test
    @DisplayName("매칭 직후(MATCHED) 방도 IN_PROGRESS로 싣고, 기록 없이 닫힌 방은 CANCELLED와 닫힌 시각을 싣는다")
    void mapsRoomStatus() {
        // given
        PlayerDraft left = new PlayerDraft(302L, NO_SHOW, RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY, null, null,
                null, RunningPlayerEndReason.LEFT_AFTER_CONFIRM, null, FINALIZED_AT);
        RunningRoom matched = room(RunningRoomStatus.MATCHED, null, left);
        RunningRoom cancelled = room(RunningRoomStatus.CANCELLED, FINALIZED_AT, left);
        ParticipantResultOutboxAdapter adapter = adapter(LIMIT);

        // when
        adapter.publish(new ParticipantResult(matched, matched.getPlayers().getFirst(), Optional.empty()));
        adapter.publish(new ParticipantResult(cancelled, cancelled.getPlayers().getFirst(), Optional.empty()));

        // then
        ArgumentCaptor<OutboxEventJpaEntity> captor = ArgumentCaptor.forClass(OutboxEventJpaEntity.class);
        verify(entityManager, times(2)).persist(captor.capture());
        assertThat(captor.getAllValues().get(0).getPayload().get("room"))
                .isEqualTo(roomBody("IN_PROGRESS", null));
        assertThat(captor.getAllValues().get(1).getPayload().get("room"))
                .isEqualTo(roomBody("CANCELLED", "2026-12-01T21:42:10+09:00"));
    }

    @Test
    @DisplayName("본문이 크기 상한을 넘으면 아웃박스에 쓰지 않고 실패시키며, ERROR 로그와 지표를 남긴다")
    void rejectsOversizedPayload() {
        // given - 픽스처 본문은 1KB를 넘는다
        ParticipantResultOutboxAdapter adapter = adapter(DataSize.ofBytes(1_024));

        // when
        LogCapture logs = LogCapture.of(ParticipantResultOutboxAdapter.class);
        try {
            assertThatThrownBy(() -> adapter.publish(completedWithRecord()))
                    .isInstanceOf(IllegalStateException.class);

            // then
            verify(entityManager, never()).persist(any());
            assertThat(meterRegistry.counter("runiverse.running.result.oversized").count()).isEqualTo(1.0);
            assertThat(logs.messages(Level.ERROR))
                    .singleElement()
                    .asString()
                    .startsWith("[러닝] 참가자 결과 쓰기 실패: 크기 상한 초과 - roomId=125, userId=" + RUNNER);
        } finally {
            logs.stop();
        }
    }

    private ParticipantResultOutboxAdapter adapter(DataSize limit) {
        return new ParticipantResultOutboxAdapter(
                new OutboxEventWriter(entityManager, new KafkaNamingProperties(Env.TEST)),
                new ParticipantResultProperties(limit), JsonMapper.builder().build(), meterRegistry);
    }

    // 픽스처(participant-result)와 같은 값 — 완주한 마지막 러너라 방이 FINISHED로 닫혔다
    private static ParticipantResult completedWithRecord() {
        PlayerDraft runner = new PlayerDraft(301L, RUNNER, RunningPlayerStatus.COMPLETED, null, null, null,
                RunningPlayerEndReason.COMPLETED, null, FINALIZED_AT);
        RunningRoom room = room(RunningRoomStatus.FINISHED, FINALIZED_AT, runner);
        RunningRecord record = RunningRecord.finish()
                .runningRoomId(ROOM_ID)
                .userId(RUNNER)
                .avgPace(502)
                .totalDistance(5000)
                .totalDuration(2512)
                .totalCalories(310)
                .gpsTrackKey("gps-tracks/01a0f2d4-6180-7000-8000-446655440000/125/2026-12-01.json")
                .segments(List.of(
                        new SegmentDraft(1, "_p~iF~ps|U_ulLnnqC_mqNvxq`@"),
                        new SegmentDraft(2, "_p~iF~ps|U_ulLnnqC")))
                .startAt(LocalDateTime.of(2026, 12, 1, 21, 0, 3))
                .endAt(LocalDateTime.of(2026, 12, 1, 21, 41, 55))
                .weatherCode(61)
                .temperature(new BigDecimal("15.0"))
                .avgCadence(168)
                .totalElevationGain(22)
                .splits(List.of(
                        SplitDraft.create(1, 1, 400, 10, 4, 0, 1,
                                LocalDateTime.of(2026, 12, 1, 21, 0, 3), LocalDateTime.of(2026, 12, 1, 21, 0, 7),
                                1, 168, null),
                        SplitDraft.create(2, 1, 454, 11, 5, 1, 2,
                                LocalDateTime.of(2026, 12, 1, 21, 0, 7), LocalDateTime.of(2026, 12, 1, 21, 0, 12),
                                1, 170, 1),
                        SplitDraft.create(3, 2, 500, 12, 6, 0, 0,
                                LocalDateTime.of(2026, 12, 1, 21, 20), LocalDateTime.of(2026, 12, 1, 21, 20, 6),
                                2, null, -1)))
                .build();
        CreatedRunningRecord ids = new CreatedRunningRecord(1_000_001L, Map.of(1, 1_000_003L, 2, 1_000_004L));
        return new ParticipantResult(room, room.getPlayers().getFirst(),
                Optional.of(new FinalizedRecord(record, ids, FINALIZED_AT)));
    }

    private static RunningRoom room(RunningRoomStatus status, LocalDateTime closeAt, PlayerDraft player) {
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.MATCH)
                .status(status)
                .startAt(START_AT)
                .matchingClosedAt(START_AT.minusMinutes(10))
                .forceFinishAt(START_AT.plusHours(6))
                .closeAt(closeAt)
                .targetDistance(5_000)
                .currentPlayerCount(2)
                .maxPlayerCount(4)
                .leaveCooldownSeconds(1_200)
                .earlyFinishCooldownSeconds(1_200)
                .players(List.of(player))
                .build();
    }

    private static Map<String, Object> roomBody(String status, String closedAt) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("closed_at", closedAt);
        return body;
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
