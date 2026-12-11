package com.runiverse.running_service.unit_test.running.presentation;

import com.runiverse.running_service.application.common.port.out.ExistsUserPort;
import com.runiverse.running_service.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_service.application.match.common.RoomChatPresenceWriter;
import com.runiverse.running_service.application.match.common.RoomInfoAssembler;
import com.runiverse.running_service.application.match.port.out.LockMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.LockMatchRoomPort;
import com.runiverse.running_service.application.match.port.out.MatchCooldownPort;
import com.runiverse.running_service.application.match.port.out.UpdateMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.UpdateMatchRoomPort;
import com.runiverse.running_service.application.running.command.result.ApplyParticipantResultCommand;
import com.runiverse.running_service.application.running.command.roomcombo.ApplyRoomCombosCommand;
import com.runiverse.running_service.application.running.command.roomcombo.ApplyRoomCombosHandler;
import com.runiverse.running_service.application.running.common.ParticipantEndReason;
import com.runiverse.running_service.application.running.common.ParticipantResult;
import com.runiverse.running_service.application.running.common.ParticipantResultApplier;
import com.runiverse.running_service.application.running.common.ReplicaLagRecorder;
import com.runiverse.running_service.application.running.common.ResultRoomStatus;
import com.runiverse.running_service.application.running.common.RunningAvgPaceRecalculator;
import com.runiverse.running_service.application.running.exception.RunningResultNotApplicableException;
import com.runiverse.running_service.application.running.port.in.ApplyParticipantResultUsecase;
import com.runiverse.running_service.application.running.port.in.ApplyRoomCombosUsecase;
import com.runiverse.running_service.application.running.port.out.RunningComboReplica;
import com.runiverse.running_service.application.running.port.out.RunningRecordReplica;
import com.runiverse.running_service.application.running.port.out.SaveRunningComboReplicaPort;
import com.runiverse.running_service.application.running.port.out.SaveRunningRecordReplicaPort;
import com.runiverse.running_service.application.user.port.out.ExistsOnboardingPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.presentation.running.kafka.InvalidRunningRoomResultMessageException;
import com.runiverse.running_service.presentation.running.kafka.RunningRoomResultListener;
import com.runiverse.running_service.presentation.running.kafka.RunningRoomResultMessageMapper;
import com.runiverse.running_service.support.ContractFixtures;
import com.runiverse.running_service.support.ContractFixtures.Fixture;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.record.TimestampType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 결과 이벤트 리스너 단위 테스트")
class RunningRoomResultListenerTest {

    private static final Fixture RESULT = ContractFixtures.load("running-room.result/participant-result");
    private static final Fixture NO_RECORD = ContractFixtures.load("running-room.result/participant-result-no-record");
    private static final Fixture COMBOS = ContractFixtures.load("running-room.result/room-combos");

    private static final String ENV = "test.";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID USER_A = UUID.fromString("01a0f2d4-6180-7000-8000-446655440000");
    private static final UUID USER_B = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");
    private static final String POLYLINE_3 = "_p~iF~ps|U_ulLnnqC_mqNvxq`@";
    private static final String POLYLINE_2 = "_p~iF~ps|U_ulLnnqC";

    @Mock
    private ApplyParticipantResultUsecase applyParticipantResultUsecase;

    @Mock
    private ApplyRoomCombosUsecase applyRoomCombosUsecase;

    private RunningRoomResultListener listener;
    private TimeZone originalZone;

    @BeforeEach
    void setUp() {
        listener = new RunningRoomResultListener(new RunningRoomResultMessageMapper(JSON),
                applyParticipantResultUsecase, applyRoomCombosUsecase);
        originalZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    }

    @AfterEach
    void tearDown() {
        TimeZone.setDefault(originalZone);
    }

    @Test
    @DisplayName("계약 픽스처의 기록 있는 참가자 결과를 모든 칸 그대로 Command로 옮긴다")
    void handlesParticipantResultWithRecord() {
        // when
        listener.onMessage(RESULT.record(ENV));

        // then
        ApplyParticipantResultCommand command = capturedResult();
        assertThat(command.topic()).isEqualTo(ENV + RESULT.topic());
        assertThat(command.eventId()).isEqualTo(RESULT.eventId());
        ParticipantResult result = command.result();
        assertThat(result.runningRoomId()).isEqualTo(new RunningRoomId(125L));
        assertThat(result.userId()).isEqualTo(new UserId(USER_A));
        assertThat(result.runningPlayerId()).isEqualTo(301L);
        assertThat(result.endReason()).isEqualTo(ParticipantEndReason.COMPLETED);
        assertThat(result.finalStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        assertThat(result.cooldownUntil()).isNull();
        assertThat(result.roomStatus()).isEqualTo(ResultRoomStatus.FINISHED);
        assertThat(result.roomClosedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 21, 42, 10));
        verifyNoInteractions(applyRoomCombosUsecase);

        RunningRecordReplica record = result.record();
        assertThat(record.runningRecordId()).isEqualTo(1_000_001L);
        assertThat(record.runningRoomId()).isEqualTo(new RunningRoomId(125L));
        assertThat(record.userId()).isEqualTo(new UserId(USER_A));
        assertThat(record.finalizedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 21, 42, 10));
        assertThat(record.startAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 21, 0, 3));
        assertThat(record.endAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 21, 41, 55));
        assertThat(record.totalDistance()).isEqualTo(5000);
        assertThat(record.totalDuration()).isEqualTo(2512);
        assertThat(record.avgPace()).isEqualTo(502);
        assertThat(record.avgCadence()).isEqualTo(168);
        assertThat(record.totalElevationGain()).isEqualTo(22);
        assertThat(record.totalCalories()).isEqualTo(310);
        assertThat(record.weatherCode()).isEqualTo(61);
        assertThat(record.temperature()).isEqualByComparingTo(new BigDecimal("15.0"));
        assertThat(record.gpsTrackKey())
                .isEqualTo("gps-tracks/01a0f2d4-6180-7000-8000-446655440000/125/2026-12-01.json");
        assertThat(record.segments()).containsExactly(
                new RunningRecordReplica.Segment(1_000_003L, 1, POLYLINE_3),
                new RunningRecordReplica.Segment(1_000_004L, 2, POLYLINE_2));
        // 필드별 배열의 i번째끼리 구간 하나가 된다 — 케이던스 · 고도 변화의 null도 그 자리에 남는다
        assertThat(record.splits()).containsExactly(
                new RunningRecordReplica.Split(1_000_003L, 1, 10, 4, 400, 168, null, 1, 0, 1,
                        LocalDateTime.of(2026, 12, 1, 21, 0, 3), LocalDateTime.of(2026, 12, 1, 21, 0, 7)),
                new RunningRecordReplica.Split(1_000_003L, 2, 11, 5, 454, 170, 1, 1, 1, 2,
                        LocalDateTime.of(2026, 12, 1, 21, 0, 7), LocalDateTime.of(2026, 12, 1, 21, 0, 12)),
                new RunningRecordReplica.Split(1_000_004L, 3, 12, 6, 500, null, -1, 2, 0, 0,
                        LocalDateTime.of(2026, 12, 1, 21, 20, 0), LocalDateTime.of(2026, 12, 1, 21, 20, 6)));
    }

    @Test
    @DisplayName("참가자 결과의 inbox 요약은 방 · 사용자 · 참가 번호 · 끝 사유 · 기록 번호 · 구간 수다 — 본문은 남기지 않는다")
    void summarizesParticipantResult() {
        // when
        listener.onMessage(RESULT.record(ENV));

        // then
        assertThat(JSON.readTree(capturedResult().summary())).isEqualTo(JSON.readTree("""
                {"running_room_id": 125, "user_id": "01a0f2d4-6180-7000-8000-446655440000",
                 "running_player_id": 301, "end_reason": "COMPLETED",
                 "running_record_id": 1000001, "split_count": 3}
                """));
    }

    @Test
    @DisplayName("계약 픽스처의 기록 없는 결과는 기록 · 닫힌 시각이 null이고 쿨다운 시각을 넘긴다")
    void handlesParticipantResultWithoutRecord() {
        // when
        listener.onMessage(NO_RECORD.record(ENV));

        // then
        ApplyParticipantResultCommand command = capturedResult();
        assertThat(command.eventId()).isEqualTo(NO_RECORD.eventId());
        ParticipantResult result = command.result();
        assertThat(result.userId()).isEqualTo(new UserId(USER_B));
        assertThat(result.runningPlayerId()).isEqualTo(302L);
        assertThat(result.endReason()).isEqualTo(ParticipantEndReason.NO_SHOW);
        assertThat(result.finalStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
        assertThat(result.cooldownUntil()).isEqualTo(LocalDateTime.of(2026, 12, 1, 21, 20));
        assertThat(result.record()).isNull();
        assertThat(result.roomStatus()).isEqualTo(ResultRoomStatus.IN_PROGRESS);
        assertThat(result.roomClosedAt()).isNull();
        assertThat(JSON.readTree(command.summary())).isEqualTo(JSON.readTree("""
                {"running_room_id": 125, "user_id": "01a0f2d4-6180-7000-8000-446655440015",
                 "running_player_id": 302, "end_reason": "NO_SHOW",
                 "running_record_id": null, "split_count": 0}
                """));
    }

    @Test
    @DisplayName("계약 픽스처의 방 콤보를 Command로 옮긴다 — 경로가 없는 콤보는 null 그대로, 요약은 방 · 콤보 수")
    void handlesRoomCombos() {
        // when
        listener.onMessage(COMBOS.record(ENV));

        // then
        ApplyRoomCombosCommand command = capturedCombos();
        assertThat(command.topic()).isEqualTo(ENV + COMBOS.topic());
        assertThat(command.eventId()).isEqualTo(COMBOS.eventId());
        assertThat(command.runningRoomId()).isEqualTo(new RunningRoomId(125L));
        assertThat(command.combos()).containsExactly(
                new RunningComboReplica(new UserId(USER_A), new UserId(USER_B), 1, 3, POLYLINE_3, POLYLINE_3,
                        LocalDateTime.of(2026, 12, 1, 21, 5), LocalDateTime.of(2026, 12, 1, 21, 11)),
                new RunningComboReplica(new UserId(USER_A), new UserId(USER_B), 2, 2, null, null,
                        LocalDateTime.of(2026, 12, 1, 21, 20), LocalDateTime.of(2026, 12, 1, 21, 24)));
        assertThat(JSON.readTree(command.summary()))
                .isEqualTo(JSON.readTree("{\"running_room_id\": 125, \"combo_count\": 2}"));
        verifyNoInteractions(applyParticipantResultUsecase);
    }

    @Test
    @DisplayName("콤보가 없는 방은 빈 목록으로 넘긴다")
    void handlesEmptyCombos() {
        // given
        ObjectNode body = COMBOS.valueCopy();
        body.putArray("combos");

        // when
        listener.onMessage(COMBOS.record(ENV, COMBOS.key(), ContractFixtures.json(body), COMBOS.eventId()));

        // then
        ApplyRoomCombosCommand command = capturedCombos();
        assertThat(command.combos()).isEmpty();
        assertThat(JSON.readTree(command.summary()))
                .isEqualTo(JSON.readTree("{\"running_room_id\": 125, \"combo_count\": 0}"));
    }

    @Test
    @DisplayName("+09:00 시각을 같은 순간의 앱 시간대 값으로 바꾼다")
    void convertsToAppTimeZone() {
        // given
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));

        // when
        listener.onMessage(RESULT.record(ENV));
        listener.onMessage(NO_RECORD.record(ENV));

        // then
        ArgumentCaptor<ApplyParticipantResultCommand> captor =
                ArgumentCaptor.forClass(ApplyParticipantResultCommand.class);
        verify(applyParticipantResultUsecase, times(2)).handle(captor.capture());
        ParticipantResult withRecord = captor.getAllValues().get(0).result();
        assertThat(withRecord.roomClosedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 12, 42, 10));
        assertThat(withRecord.record().finalizedAt()).isEqualTo(LocalDateTime.of(2026, 12, 1, 12, 42, 10));
        assertThat(withRecord.record().splits().getFirst().startAt())
                .isEqualTo(LocalDateTime.of(2026, 12, 1, 12, 0, 3));
        assertThat(captor.getAllValues().get(1).result().cooldownUntil())
                .isEqualTo(LocalDateTime.of(2026, 12, 1, 12, 20));
    }

    @Test
    @DisplayName("모르는 필드는 무시한다 — 계약은 더하기만 한다")
    void ignoresUnknownFields() {
        // given
        ObjectNode body = RESULT.valueCopy();
        body.put("added_later", "모르는 필드");
        record(body).put("added_later", "모르는 필드");
        splits(body).putArray("added_later").add(1).add(2).add(3);

        // when
        listener.onMessage(RESULT.record(ENV, RESULT.key(), ContractFixtures.json(body), RESULT.eventId()));

        // then
        assertThat(capturedResult().result().record().splits()).hasSize(3);
    }

    @Test
    @DisplayName("픽스처 기록은 반영 서비스의 내용 검사를 통과한다 — 검사 뒤 첫 단계(참가 행 잠금)까지 간다")
    void fixtureRecordPassesApplierContentCheck() {
        // given — 내용 검사(번호 연속 · 경로 이음 · 구간 인덱스)를 통과해야 잠금을 부른다
        listener.onMessage(RESULT.record(ENV));
        ParticipantResult result = capturedResult().result();
        LockMatchApplicationPort lockMatchApplicationPort = mock(LockMatchApplicationPort.class);
        given(lockMatchApplicationPort.lockInRoom(result.runningRoomId(), result.userId()))
                .willReturn(Optional.empty());
        ParticipantResultApplier applier = new ParticipantResultApplier(lockMatchApplicationPort,
                mock(LockMatchRoomPort.class), mock(SaveRunningRecordReplicaPort.class),
                mock(UpdateMatchApplicationPort.class), mock(UpdateMatchRoomPort.class),
                mock(MatchCooldownPort.class), mock(RunningAvgPaceRecalculator.class), mock(ExistsUserPort.class),
                mock(ExistsOnboardingPort.class), mock(RoomChatPresenceWriter.class),
                mock(RoomInfoAssembler.class), mock(ApplicationEventPublisher.class));

        // when & then
        assertThatThrownBy(() -> applier.apply(result))
                .isInstanceOf(RunningResultNotApplicableException.class)
                .hasMessageContaining("참가 행이 없다");
        verify(lockMatchApplicationPort).lockInRoom(result.runningRoomId(), result.userId());
    }

    @Test
    @DisplayName("픽스처 콤보는 방 콤보 반영의 경로 점 수 검사를 통과해 사본에 넣는다")
    void fixtureCombosPassApplierCheck() {
        // given
        listener.onMessage(COMBOS.record(ENV));
        ApplyRoomCombosCommand command = capturedCombos();
        RecordInboxEventPort recordInboxEventPort = mock(RecordInboxEventPort.class);
        SaveRunningComboReplicaPort saveRunningComboReplicaPort = mock(SaveRunningComboReplicaPort.class);
        given(recordInboxEventPort.recordIfAbsent(eq(command.topic()), eq(command.eventId()), eq("125"), anyString()))
                .willReturn(true);

        // when
        new ApplyRoomCombosHandler(recordInboxEventPort, saveRunningComboReplicaPort, mock(ReplicaLagRecorder.class)).handle(command);

        // then
        verify(saveRunningComboReplicaPort).insertIfAbsent(command.runningRoomId(), command.combos());
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @NullSource
    @ValueSource(strings = {"", "   ", "01234567890123456789012345678901234567890123456789012345678901234"})
    @DisplayName("헤더 id가 없거나 형식이 틀리면 예외로 올려 보관되게 한다 — 건너뛰지 않는다")
    void rejectsInvalidEventId(String eventId) {
        assertRejected(RESULT.record(ENV, RESULT.key(), RESULT.valueJson(), eventId));
        assertRejected(COMBOS.record(ENV, COMBOS.key(), COMBOS.valueJson(), eventId));
    }

    @Test
    @DisplayName("본문의 방 번호와 Kafka key가 다르면 예외로 올린다")
    void rejectsKeyMismatch() {
        assertRejected(RESULT.record(ENV, "999", RESULT.valueJson(), RESULT.eventId()));
        assertRejected(COMBOS.record(ENV, "999", COMBOS.valueJson(), COMBOS.eventId()));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @NullSource
    @ValueSource(strings = {"not-json", "null", "[]", "\"PARTICIPANT_RESULT\""})
    @DisplayName("본문이 없거나 JSON 객체가 아니면 예외로 올린다")
    void rejectsMalformedBody(String body) {
        assertRejected(RESULT.record(ENV, RESULT.key(), body, RESULT.eventId()));
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("participantViolations")
    @DisplayName("참가자 결과가 계약을 어기면 예외로 올린다(D-112)")
    void rejectsParticipantResultViolations(String name, Consumer<ObjectNode> violation) {
        // given
        ObjectNode body = RESULT.valueCopy();
        violation.accept(body);

        // when & then
        assertRejected(RESULT.record(ENV, RESULT.key(), ContractFixtures.json(body), RESULT.eventId()));
    }

    static Stream<Arguments> participantViolations() {
        return Stream.of(
                violation("모르는 schema_version", body -> body.put("schema_version", 2)),
                violation("schema_version이 문자열", body -> body.put("schema_version", "1")),
                violation("schema_version 없음", body -> body.remove("schema_version")),
                violation("모르는 event_type", body -> body.put("event_type", "ROOM_CLOSED")),
                violation("event_type 없음", body -> body.remove("event_type")),
                violation("방 번호 없음", body -> body.remove("running_room_id")),
                violation("사용자 없음", body -> body.remove("user_id")),
                violation("사용자 형식 불일치", body -> body.put("user_id", "not-a-uuid")),
                violation("참가 번호 없음", body -> body.remove("running_player_id")),
                violation("모르는 end_reason", body -> body.put("end_reason", "TIMEOUT")),
                violation("end_reason ACCOUNT_DELETION(14-6에서만 온다)",
                        body -> body.put("end_reason", "ACCOUNT_DELETION")),
                violation("모르는 final_status", body -> body.put("final_status", "FINISHED")),
                violation("final_status가 끝 상태가 아님(RUNNING)", body -> body.put("final_status", "RUNNING")),
                violation("final_status가 끝 상태가 아님(JOINED)", body -> body.put("final_status", "JOINED")),
                violation("방 상태 없음", body -> body.remove("room")),
                violation("모르는 room.status", body -> room(body).put("status", "MATCHED")),
                violation("진행 중인데 closed_at이 있음", body -> room(body).put("status", "IN_PROGRESS")),
                violation("닫혔는데 closed_at이 없음", body -> room(body).putNull("closed_at")),
                violation("시각 형식 불일치", body -> record(body).put("start_at", "2026-12-01 21:00:03")),
                violation("기록 번호가 1,000,000 미만", body -> record(body).put("running_record_id", 999_999)),
                violation("기록 필수 값 없음(gps_track_key)", body -> record(body).putNull("gps_track_key")),
                violation("기록 필수 값 없음(finalized_at)", body -> record(body).remove("finalized_at")),
                violation("기록 조각 목록 없음", body -> record(body).remove("segments")),
                violation("기록 구간 없음", body -> record(body).remove("splits")),
                violation("조각 번호가 1,000,000 미만", body -> segment(body, 0).put("running_segment_id", 999_999)),
                violation("조각 번호가 겹침", body -> segment(body, 1).put("running_segment_id", 1_000_003)),
                violation("조각 경로 없음", body -> segment(body, 0).putNull("route_polyline")),
                violation("구간 배열 없음(nullable 칸도 배열은 필수)", body -> splits(body).remove("avg_cadence")),
                violation("구간 배열 길이가 다름", body -> ((ArrayNode) splits(body).get("distance")).remove(2)),
                violation("구간 필수 원소가 null",
                        body -> ((ArrayNode) splits(body).get("distance")).set(1, NullNode.getInstance())),
                violation("구간 조각 번호가 null",
                        body -> ((ArrayNode) splits(body).get("running_segment_id")).set(0, NullNode.getInstance()))
        );
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @MethodSource("comboViolations")
    @DisplayName("방 콤보가 계약을 어기면 예외로 올린다")
    void rejectsRoomCombosViolations(String name, Consumer<ObjectNode> violation) {
        // given
        ObjectNode body = COMBOS.valueCopy();
        violation.accept(body);

        // when & then
        assertRejected(COMBOS.record(ENV, COMBOS.key(), ContractFixtures.json(body), COMBOS.eventId()));
    }

    static Stream<Arguments> comboViolations() {
        return Stream.of(
                violation("모르는 schema_version", body -> body.put("schema_version", 2)),
                violation("방 번호 없음", body -> body.remove("running_room_id")),
                violation("콤보 목록 없음", body -> body.remove("combos")),
                violation("콤보 원소가 null", body -> ((ArrayNode) body.get("combos")).add(NullNode.getInstance())),
                violation("앞 사용자 없음", body -> combo(body, 0).remove("first_user_id")),
                violation("뒤 사용자 없음", body -> combo(body, 1).putNull("second_user_id")),
                violation("순번 없음", body -> combo(body, 0).remove("segment_number")),
                violation("콤보 횟수 없음", body -> combo(body, 0).putNull("combo_count")),
                violation("시작 시각 없음", body -> combo(body, 1).remove("start_at")),
                violation("끝 시각 없음", body -> combo(body, 1).putNull("end_at"))
        );
    }

    private static Arguments violation(String name, Consumer<ObjectNode> violation) {
        return Arguments.of(name, violation);
    }

    private static ObjectNode room(ObjectNode body) {
        return (ObjectNode) body.get("room");
    }

    private static ObjectNode record(ObjectNode body) {
        return (ObjectNode) body.get("record");
    }

    private static ObjectNode segment(ObjectNode body, int index) {
        return (ObjectNode) record(body).get("segments").get(index);
    }

    private static ObjectNode splits(ObjectNode body) {
        return (ObjectNode) record(body).get("splits");
    }

    private static ObjectNode combo(ObjectNode body, int index) {
        return (ObjectNode) body.get("combos").get(index);
    }

    private void assertRejected(ConsumerRecord<String, String> record) {
        assertThatThrownBy(() -> listener.onMessage(record))
                .isInstanceOf(InvalidRunningRoomResultMessageException.class);
        verifyNoInteractions(applyParticipantResultUsecase, applyRoomCombosUsecase);
    }

    @Test
    @DisplayName("레코드 시각을 반영 지연의 시작으로 넘긴다 — 결과 · 콤보 모두")
    void passesRecordTimestampAsOccurredAt() {
        // given
        long timestamp = Instant.parse("2026-12-01T12:42:10Z").toEpochMilli();

        // when
        listener.onMessage(withTimestamp(RESULT.record(ENV), timestamp));
        listener.onMessage(withTimestamp(COMBOS.record(ENV), timestamp));

        // then
        assertThat(capturedResult().occurredAt()).isEqualTo(Instant.ofEpochMilli(timestamp));
        assertThat(capturedCombos().occurredAt()).isEqualTo(Instant.ofEpochMilli(timestamp));
    }

    @Test
    @DisplayName("레코드 시각이 없으면(-1) 반영 지연의 시작을 비운다 — 반영은 그대로 한다")
    void leavesOccurredAtEmptyWithoutTimestamp() {
        // when
        listener.onMessage(RESULT.record(ENV));
        listener.onMessage(COMBOS.record(ENV));

        // then
        assertThat(capturedResult().occurredAt()).isNull();
        assertThat(capturedCombos().occurredAt()).isNull();
    }

    private static ConsumerRecord<String, String> withTimestamp(ConsumerRecord<String, String> record, long timestamp) {
        return new ConsumerRecord<>(record.topic(), record.partition(), record.offset(), timestamp,
                TimestampType.CREATE_TIME, -1, -1, record.key(), record.value(), record.headers(), Optional.empty());
    }

    private ApplyParticipantResultCommand capturedResult() {
        ArgumentCaptor<ApplyParticipantResultCommand> command =
                ArgumentCaptor.forClass(ApplyParticipantResultCommand.class);
        verify(applyParticipantResultUsecase).handle(command.capture());
        return command.getValue();
    }

    private ApplyRoomCombosCommand capturedCombos() {
        ArgumentCaptor<ApplyRoomCombosCommand> command = ArgumentCaptor.forClass(ApplyRoomCombosCommand.class);
        verify(applyRoomCombosUsecase).handle(command.capture());
        return command.getValue();
    }
}
