package com.runiverse.running_session.unit_test.running.application;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.running.command.roomstart.StartRunningRoomCommand;
import com.runiverse.running_session.application.running.command.roomstart.StartRunningRoomHandler;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.UpdateRunningRoomStatusPort;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.support.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("시작 예약 방 전이 단위 테스트")
class StartRunningRoomHandlerTest {

    private static final long ROOM_ID = 125L;
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 9, 19, 0);
    private static final UUID USER = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");

    @Mock
    private LockRunningRoomPort lockRunningRoomPort;
    @Mock
    private UpdateRunningRoomStatusPort updateRunningRoomStatusPort;

    private StartRunningRoomHandler handler;
    private LogCapture log;

    @BeforeEach
    void setUp() {
        handler = new StartRunningRoomHandler(lockRunningRoomPort, updateRunningRoomStatusPort);
        log = LogCapture.of(StartRunningRoomHandler.class);
    }

    @AfterEach
    void tearDown() {
        log.stop();
    }

    @Test
    @DisplayName("아무도 시작 메시지를 보내지 않은 확정 방을 정각에 STARTED로 올린다")
    void startsMatchedRoom() {
        // given
        givenRoom(room(RunningRoomStatus.MATCHED, null, joined()));

        // when
        handler.handle(new StartRunningRoomCommand(ROOM_ID));

        // then
        ArgumentCaptor<RunningRoom> updated = ArgumentCaptor.forClass(RunningRoom.class);
        verify(updateRunningRoomStatusPort).updateRoomStatus(updated.capture());
        assertThat(updated.getValue().getStatus()).isEqualTo(RunningRoomStatus.STARTED);
    }

    @Test
    @DisplayName("먼저 붙은 참가자가 올린 방은 두 번 올리지 않는다 — 상태 재확인이 곧 멱등성이다")
    void skipsStartedRoom() {
        // given
        givenRoom(room(RunningRoomStatus.STARTED, null, joined()));

        // when
        handler.handle(new StartRunningRoomCommand(ROOM_ID));

        // then
        verifyNoInteractions(updateRunningRoomStatusPort);
    }

    @Test
    @DisplayName("이미 닫힌 방은 되살리지 않는다")
    void skipsClosedRoom() {
        // given
        givenRoom(room(RunningRoomStatus.CANCELLED, START_AT, new PlayerDraft(301L, USER,
                RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY, null, null, null, RunningPlayerEndReason.NO_SHOW, null,
                START_AT)));

        // when
        handler.handle(new StartRunningRoomCommand(ROOM_ID));

        // then
        verifyNoInteractions(updateRunningRoomStatusPort);
    }

    @Test
    @DisplayName("방이 없으면 ERROR로 남기고 끝낸다 — 예약은 방 확정과 같은 트랜잭션에 들어가 있을 수 없는 경우다")
    void logsMissingRoom() {
        // given
        given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.empty());

        // when
        handler.handle(new StartRunningRoomCommand(ROOM_ID));

        // then
        verifyNoInteractions(updateRunningRoomStatusPort);
        assertThat(log.messages(Level.ERROR)).containsExactly("[러닝] 방 시작 건너뜀: 방 없음 - roomId=" + ROOM_ID);
    }

    private void givenRoom(RunningRoom room) {
        given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room));
    }

    private static PlayerDraft joined() {
        return new PlayerDraft(301L, USER, RunningPlayerStatus.JOINED, "완두콩", null, new BigDecimal("68.5"), null, null, null);
    }

    static RunningRoom room(RunningRoomStatus status, LocalDateTime closeAt, PlayerDraft player) {
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.MATCH)
                .status(status)
                .startAt(START_AT)
                .matchingClosedAt(START_AT.minusMinutes(10))
                .forceFinishAt(START_AT.plusHours(6))
                .closeAt(closeAt)
                .targetDistance(5_000)
                .currentPlayerCount(1)
                .maxPlayerCount(4)
                .leaveCooldownSeconds(1_200)
                .earlyFinishCooldownSeconds(1_200)
                .players(List.of(player))
                .build();
    }
}
