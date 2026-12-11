package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_session.application.running.command.confirmroom.ConfirmRunningRoomCommand;
import com.runiverse.running_session.application.running.command.confirmroom.ConfirmRunningRoomCommand.Player;
import com.runiverse.running_session.application.running.command.confirmroom.ConfirmRunningRoomHandler;
import com.runiverse.running_session.application.running.common.RoomConfirmedLagRecorder;
import com.runiverse.running_session.application.running.common.RunningScheduleProperties;
import com.runiverse.running_session.application.running.port.out.RecordRoomConfirmedMetricPort;
import com.runiverse.running_session.application.running.port.out.SaveConfirmedRoomPort;
import com.runiverse.running_session.application.scheduling.port.out.ScheduleJobPort;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.exception.DuplicateRoomPlayerException;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("방 확정 반영 핸들러 단위 테스트")
class ConfirmRunningRoomHandlerTest {

    private static final String TOPIC = "test.running-room.confirmed";
    private static final String EVENT_ID = "01a1ee0f-4fee-7741-a7b1-7eeb86bb369f";
    private static final String PAYLOAD = "{\"running_room_id\":125}";
    private static final long ROOM_ID = 125L;
    private static final UUID USER_A = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UUID USER_B = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f36");
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 2, 20, 0);
    private static final LocalDateTime FORCE_FINISH_AT = START_AT.plusHours(6);
    private static final Instant OCCURRED_AT = Instant.parse("2026-12-02T10:50:00Z");

    @Mock
    private RecordInboxEventPort recordInboxEventPort;
    @Mock
    private SaveConfirmedRoomPort saveConfirmedRoomPort;
    @Mock
    private ScheduleJobPort scheduleJobPort;
    @Mock
    private RecordRoomConfirmedMetricPort recordRoomConfirmedMetricPort;

    private ConfirmRunningRoomHandler handler;

    @BeforeEach
    void setUp() {
        handler = new ConfirmRunningRoomHandler(recordInboxEventPort, saveConfirmedRoomPort, scheduleJobPort,
                new RunningScheduleProperties(Duration.ofSeconds(10)),
                new RoomConfirmedLagRecorder(recordRoomConfirmedMetricPort));
    }

    @Test
    @DisplayName("처음 받은 매칭 방 확정이면 방과 참가자를 넣고 시작 통지 · 시작 · 강제 종료 예약을 건다")
    void savesMatchRoomAndSchedules() {
        // given
        givenFirstEvent();
        given(saveConfirmedRoomPort.saveIfAbsent(any())).willReturn(true);

        // when
        handler.handle(matchCommand(List.of(player(USER_A, 301L), player(USER_B, 302L))));

        // then
        ArgumentCaptor<RunningRoom> saved = ArgumentCaptor.forClass(RunningRoom.class);
        verify(saveConfirmedRoomPort).saveIfAbsent(saved.capture());
        RunningRoom room = saved.getValue();
        assertThat(room.getRunningRoomId().value()).isEqualTo(ROOM_ID);
        assertThat(room.getPlayers()).hasSize(2);
        assertThat(room.getPlayerCount().current()).isEqualTo(2);
        verify(scheduleJobPort).schedule(ScheduledJobType.RUNNING_READY, ROOM_ID, START_AT.minusSeconds(10));
        verify(scheduleJobPort).schedule(ScheduledJobType.RUNNING_START, ROOM_ID, START_AT);
        verify(scheduleJobPort).schedule(ScheduledJobType.RUNNING_FORCE_FINISH, ROOM_ID, FORCE_FINISH_AT);
    }

    @Test
    @DisplayName("솔로 방은 넣기만 하고 예약을 걸지 않는다")
    void soloRoomHasNoSchedule() {
        // given
        givenFirstEvent();
        given(saveConfirmedRoomPort.saveIfAbsent(any())).willReturn(true);

        // when
        handler.handle(new ConfirmRunningRoomCommand(TOPIC, EVENT_ID, ROOM_ID, RunningRoomType.SOLO, START_AT,
                null, null, null, 1, 0, 0, List.of(player(USER_A, 301L)), PAYLOAD, OCCURRED_AT));

        // then
        verify(saveConfirmedRoomPort).saveIfAbsent(any());
        verifyNoInteractions(scheduleJobPort);
    }

    @Test
    @DisplayName("이미 처리한 이벤트면 방을 넣지도 예약을 걸지도 않는다")
    void skipsDuplicateEvent() {
        // given
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, String.valueOf(ROOM_ID), PAYLOAD))
                .willReturn(false);

        // when
        handler.handle(matchCommand(List.of(player(USER_A, 301L))));

        // then -> 다시 받은 것은 받기 지연에 넣지 않는다
        verifyNoInteractions(saveConfirmedRoomPort, scheduleJobPort, recordRoomConfirmedMetricPort);
    }

    @Test
    @DisplayName("같은 방이 이미 있으면 덮어쓰지 않고 예약도 다시 걸지 않는다")
    void keepsExistingRoom() {
        // given
        givenFirstEvent();
        given(saveConfirmedRoomPort.saveIfAbsent(any())).willReturn(false);

        // when
        handler.handle(matchCommand(List.of(player(USER_A, 301L))));

        // then
        verifyNoInteractions(scheduleJobPort);
    }

    @Test
    @DisplayName("확정 규칙을 어긴 방(같은 사용자 두 번)이면 예외를 올리고 저장하지 않는다 — 리스너 쪽이 보관한다")
    void rejectsInvalidRoom() {
        // given
        givenFirstEvent();

        // when & then
        assertThatThrownBy(() -> handler.handle(matchCommand(List.of(player(USER_A, 301L), player(USER_A, 302L)))))
                .isInstanceOf(DuplicateRoomPlayerException.class);
        verify(saveConfirmedRoomPort, never()).saveIfAbsent(any());
        verifyNoInteractions(scheduleJobPort);
    }

    @Test
    @DisplayName("처음 받은 이벤트면 레코드 시각부터의 받기 지연을 남긴다")
    void recordsLagForFirstEvent() {
        // given -> 단위 테스트는 트랜잭션 동기화가 없어 바로 성공으로 남긴다
        givenFirstEvent();
        given(saveConfirmedRoomPort.saveIfAbsent(any())).willReturn(true);

        // when
        handler.handle(matchCommand(List.of(player(USER_A, 301L))));

        // then
        verify(recordRoomConfirmedMetricPort).confirmed(eq(OCCURRED_AT), any(Instant.class), eq(true));
    }

    @Test
    @DisplayName("레코드 시각이 없으면 받기 지연을 남기지 않는다")
    void skipsLagWithoutRecordTime() {
        // given
        givenFirstEvent();
        given(saveConfirmedRoomPort.saveIfAbsent(any())).willReturn(true);

        // when
        handler.handle(new ConfirmRunningRoomCommand(TOPIC, EVENT_ID, ROOM_ID, RunningRoomType.SOLO, START_AT,
                null, null, null, 1, 0, 0, List.of(player(USER_A, 301L)), PAYLOAD, null));

        // then
        verifyNoInteractions(recordRoomConfirmedMetricPort);
    }

    private void givenFirstEvent() {
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, String.valueOf(ROOM_ID), PAYLOAD))
                .willReturn(true);
    }

    private static ConfirmRunningRoomCommand matchCommand(List<Player> players) {
        return new ConfirmRunningRoomCommand(TOPIC, EVENT_ID, ROOM_ID, RunningRoomType.MATCH, START_AT,
                START_AT.minusMinutes(10), FORCE_FINISH_AT, 5000, 4, 1200, 1200, players, PAYLOAD, OCCURRED_AT);
    }

    private static Player player(UUID userId, long runningPlayerId) {
        return new Player(userId, runningPlayerId, new BigDecimal("65.5"), "완두콩", null);
    }
}
