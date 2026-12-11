package com.runiverse.running_session.unit_test.running.presentation;

import com.runiverse.running_session.application.running.command.confirmroom.ConfirmRunningRoomCommand;
import com.runiverse.running_session.application.running.port.in.ConfirmRunningRoomUsecase;
import com.runiverse.running_session.domain.running.room.exception.UnsupportedRunningRoomTypeException;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.presentation.running.kafka.InvalidRoomConfirmedMessageException;
import com.runiverse.running_session.presentation.running.kafka.RoomConfirmedListener;
import com.runiverse.running_session.presentation.running.kafka.RoomConfirmedMessageMapper;
import com.runiverse.running_session.support.ContractFixtures;
import com.runiverse.running_session.support.ContractFixtures.Fixture;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.record.TimestampType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("방 확정 이벤트 리스너 단위 테스트")
class RoomConfirmedListenerTest {

    private static final Fixture MATCH = ContractFixtures.load("running-room.confirmed/match");
    private static final Fixture SOLO = ContractFixtures.load("running-room.confirmed/solo");

    private static final String ENV = "test.";
    private static final UUID USER_A = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");
    private static final String PROFILE_IMAGE_KEY =
            "profiles/01a0f2d4-6180-7000-8000-446655440015/01a0f2d5-2b3c-7000-8000-000000000a01.jpg";

    @Mock
    private ConfirmRunningRoomUsecase usecase;

    private RoomConfirmedListener listener;
    private TimeZone originalZone;

    @BeforeEach
    void setUp() {
        listener = new RoomConfirmedListener(new RoomConfirmedMessageMapper(JsonMapper.builder().build()), usecase);
        originalZone = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Seoul"));
    }

    @AfterEach
    void tearDown() {
        TimeZone.setDefault(originalZone);
    }

    @Test
    @DisplayName("계약 픽스처의 매칭 방 확정을 Command로 옮긴다 — 헤더 id · 토픽 · 본문 원문과 모든 칸을 넘긴다")
    void handlesMatchRoom() {
        // when
        listener.onMessage(MATCH.record(ENV));

        // then
        ConfirmRunningRoomCommand command = captured();
        assertThat(command.topic()).isEqualTo(ENV + MATCH.topic());
        assertThat(command.eventId()).isEqualTo(MATCH.eventId());
        assertThat(command.payload()).isEqualTo(MATCH.valueJson());
        assertThat(command.runningRoomId()).isEqualTo(125L);
        assertThat(command.roomType()).isEqualTo(RunningRoomType.MATCH);
        assertThat(command.startAt()).isEqualTo(LocalDateTime.of(2026, 12, 5, 19, 0));
        assertThat(command.matchingClosedAt()).isEqualTo(LocalDateTime.of(2026, 12, 5, 18, 50));
        assertThat(command.forceFinishAt()).isEqualTo(LocalDateTime.of(2026, 12, 6, 1, 0));
        assertThat(command.targetDistance()).isEqualTo(5000);
        assertThat(command.maxPlayerCount()).isEqualTo(4);
        assertThat(command.leaveCooldownSeconds()).isEqualTo(1200);
        assertThat(command.earlyFinishCooldownSeconds()).isEqualTo(1200);
        assertThat(command.players()).containsExactly(new ConfirmRunningRoomCommand.Player(
                USER_A, 301L, new BigDecimal("68.5"), "완두콩", PROFILE_IMAGE_KEY));
    }

    @Test
    @DisplayName("Kafka 레코드 시각을 받기 지연 기준으로 넘기고, 시각이 없으면 null로 넘긴다")
    void passesRecordTimestamp() {
        // given -> 레코드 시각은 메인 커넥터가 이벤트를 처리한 때다
        ConsumerRecord<String, String> base = MATCH.record(ENV);
        long timestamp = 1_796_000_000_000L;
        ConsumerRecord<String, String> stamped = new ConsumerRecord<>(base.topic(), base.partition(), base.offset(),
                timestamp, TimestampType.CREATE_TIME, -1, -1, base.key(), base.value(), base.headers(),
                Optional.empty());

        // when
        listener.onMessage(stamped);
        listener.onMessage(base);

        // then
        ArgumentCaptor<ConfirmRunningRoomCommand> captor = ArgumentCaptor.forClass(ConfirmRunningRoomCommand.class);
        verify(usecase, times(2)).handle(captor.capture());
        assertThat(captor.getAllValues().get(0).occurredAt()).isEqualTo(Instant.ofEpochMilli(timestamp));
        assertThat(captor.getAllValues().get(1).occurredAt()).isNull();
    }

    @Test
    @DisplayName("계약 픽스처의 혼자 달리기는 마감 · 강제 종료 · 목표 · 사진이 null인 채로 넘긴다")
    void handlesSoloRoom() {
        // when
        listener.onMessage(SOLO.record(ENV));

        // then
        ConfirmRunningRoomCommand command = captured();
        assertThat(command.runningRoomId()).isEqualTo(126L);
        assertThat(command.roomType()).isEqualTo(RunningRoomType.SOLO);
        assertThat(command.matchingClosedAt()).isNull();
        assertThat(command.forceFinishAt()).isNull();
        assertThat(command.targetDistance()).isNull();
        assertThat(command.maxPlayerCount()).isEqualTo(1);
        assertThat(command.players()).containsExactly(new ConfirmRunningRoomCommand.Player(
                USER_A, 302L, new BigDecimal("68.5"), "완두콩", null));
    }

    @Test
    @DisplayName("이탈 쿨다운과 조기 종료 쿨다운을 각자의 칸에서 읽는다")
    void readsCooldownsFromTheirOwnKeys() {
        // given — 픽스처는 두 값이 같아 서로 바뀌어도 모른다
        ObjectNode body = MATCH.valueCopy();
        ((ObjectNode) body.get("cooldowns")).put("early_finish_seconds", 600);

        // when
        listener.onMessage(MATCH.record(ENV, MATCH.key(), ContractFixtures.json(body), MATCH.eventId()));

        // then
        ConfirmRunningRoomCommand command = captured();
        assertThat(command.leaveCooldownSeconds()).isEqualTo(1200);
        assertThat(command.earlyFinishCooldownSeconds()).isEqualTo(600);
    }

    @Test
    @DisplayName("모르는 필드는 무시한다 — 계약은 더하기만 한다")
    void ignoresUnknownFields() {
        // given
        ObjectNode body = MATCH.valueCopy();
        body.put("added_later", "모르는 필드");
        ((ObjectNode) body.get("players").get(0)).put("added_later", "모르는 필드");

        // when
        listener.onMessage(MATCH.record(ENV, MATCH.key(), ContractFixtures.json(body), MATCH.eventId()));

        // then
        assertThat(captured().runningRoomId()).isEqualTo(125L);
    }

    @Test
    @DisplayName("+09:00 시각을 같은 순간의 앱 시간대 값으로 바꾼다")
    void convertsToAppTimeZone() {
        // given
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));

        // when
        listener.onMessage(MATCH.record(ENV));

        // then
        assertThat(captured().startAt()).isEqualTo(LocalDateTime.of(2026, 12, 5, 10, 0));
    }

    @Test
    @DisplayName("헤더 id가 없으면 예외로 올려 보관되게 한다 — 건너뛰지 않는다")
    void rejectsMissingEventId() {
        assertThatThrownBy(() -> listener.onMessage(MATCH.record(ENV, MATCH.key(), MATCH.valueJson(), null)))
                .isInstanceOf(InvalidRoomConfirmedMessageException.class);
        verifyNoInteractions(usecase);
    }

    @Test
    @DisplayName("본문의 방 번호와 Kafka key가 다르면 예외로 올린다")
    void rejectsKeyMismatch() {
        assertThatThrownBy(() -> listener.onMessage(MATCH.record(ENV, "999", MATCH.valueJson(), MATCH.eventId())))
                .isInstanceOf(InvalidRoomConfirmedMessageException.class);
        verifyNoInteractions(usecase);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-json",
            "null",
            "{\"schema_version\":2,\"event_type\":\"ROOM_CONFIRMED\",\"running_room_id\":125}",
            "{\"schema_version\":1,\"event_type\":\"USER_CHANGED\",\"running_room_id\":125}",
            "{\"schema_version\":1,\"event_type\":\"ROOM_CONFIRMED\",\"running_room_id\":125,\"room_type\":\"MATCH\"}"
    })
    @DisplayName("본문 형식 · 모르는 버전 · 다른 이벤트 · 필수 값 없음은 예외로 올린다")
    void rejectsContractViolations(String body) {
        assertThatThrownBy(() -> listener.onMessage(MATCH.record(ENV, MATCH.key(), body, MATCH.eventId())))
                .isInstanceOf(InvalidRoomConfirmedMessageException.class);
        verifyNoInteractions(usecase);
    }

    @Test
    @DisplayName("참가자 필수 값(몸무게)이 없으면 예외로 올린다")
    void rejectsMissingPlayerValue() {
        // given
        ObjectNode body = MATCH.valueCopy();
        ((ObjectNode) body.get("players").get(0)).remove("weight_kg");

        // when & then
        assertThatThrownBy(() -> listener.onMessage(
                MATCH.record(ENV, MATCH.key(), ContractFixtures.json(body), MATCH.eventId())))
                .isInstanceOf(InvalidRoomConfirmedMessageException.class);
        verifyNoInteractions(usecase);
    }

    @Test
    @DisplayName("모르는 방 종류는 도메인 예외로 올린다")
    void rejectsUnknownRoomType() {
        // given
        ObjectNode body = MATCH.valueCopy().put("room_type", "GROUP");

        // when & then
        assertThatThrownBy(() -> listener.onMessage(
                MATCH.record(ENV, MATCH.key(), ContractFixtures.json(body), MATCH.eventId())))
                .isInstanceOf(UnsupportedRunningRoomTypeException.class);
        verifyNoInteractions(usecase);
    }

    private ConfirmRunningRoomCommand captured() {
        ArgumentCaptor<ConfirmRunningRoomCommand> command = ArgumentCaptor.forClass(ConfirmRunningRoomCommand.class);
        verify(usecase).handle(command.capture());
        return command.getValue();
    }
}
