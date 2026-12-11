package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.ready.NotifyRunningReadyCommand;
import com.runiverse.running_session.application.running.command.ready.NotifyRunningReadyHandler;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.PublishRunningReadyPort;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("곧 시작 통지 예약 단위 테스트")
class NotifyRunningReadyHandlerTest {

    private static final long ROOM_ID = 125L;
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 9, 19, 0);
    private static final UUID USER = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");

    @Mock
    private LoadRunningRoomPort loadRunningRoomPort;
    @Mock
    private PublishRunningReadyPort publishRunningReadyPort;

    private NotifyRunningReadyHandler handler;

    @BeforeEach
    void setUp() {
        handler = new NotifyRunningReadyHandler(loadRunningRoomPort, publishRunningReadyPort);
    }

    @Test
    @DisplayName("확정된 방이면 방 번호와 시작 시각을 방 채널로 낸다 — 남은 시간은 받는 인스턴스가 잰다")
    void publishesForMatchedRoom() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(
                StartRunningRoomHandlerTest.room(RunningRoomStatus.MATCHED, null, joined())));

        // when
        handler.handle(new NotifyRunningReadyCommand(ROOM_ID));

        // then
        verify(publishRunningReadyPort).publish(ROOM_ID, START_AT);
    }

    @Test
    @DisplayName("누군가 먼저 시작한 방에는 보내지 않는다 — 앱은 이미 러닝 화면이다")
    void skipsStartedRoom() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(
                StartRunningRoomHandlerTest.room(RunningRoomStatus.STARTED, null, joined())));

        // when
        handler.handle(new NotifyRunningReadyCommand(ROOM_ID));

        // then
        verifyNoInteractions(publishRunningReadyPort);
    }

    @Test
    @DisplayName("닫힌 방에는 보내지 않는다 — 취소된 방에 시작을 알리면 앱이 러닝 화면으로 튄다")
    void skipsClosedRoom() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(
                StartRunningRoomHandlerTest.room(RunningRoomStatus.CANCELLED, START_AT, new PlayerDraft(301L, USER,
                        RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY, null, null, null,
                        RunningPlayerEndReason.NO_SHOW, null, START_AT))));

        // when
        handler.handle(new NotifyRunningReadyCommand(ROOM_ID));

        // then
        verifyNoInteractions(publishRunningReadyPort);
    }

    @Test
    @DisplayName("방이 없으면 보내지 않는다")
    void skipsMissingRoom() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.empty());

        // when
        handler.handle(new NotifyRunningReadyCommand(ROOM_ID));

        // then
        verifyNoInteractions(publishRunningReadyPort);
    }

    private static PlayerDraft joined() {
        return new PlayerDraft(301L, USER, RunningPlayerStatus.JOINED, "완두콩", null, new BigDecimal("68.5"), null, null, null);
    }
}
