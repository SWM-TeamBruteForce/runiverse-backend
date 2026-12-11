package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.start.StartRunningCommand;
import com.runiverse.running_session.application.running.command.start.StartRunningHandler;
import com.runiverse.running_session.application.running.command.start.StartRunningResult;
import com.runiverse.running_session.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_session.application.running.exception.RunningNotStartableException;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.UpdateRunningStatusPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 시작 핸들러 단위 테스트")
class StartRunningHandlerTest {

    private static final long ROOM_ID = 125L;
    private static final UUID USER_A = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UUID USER_B = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f36");
    private static final StartRunningCommand COMMAND = new StartRunningCommand(USER_A, ROOM_ID);

    @Mock
    private LockRunningRoomPort lockRunningRoomPort;
    @Mock
    private UpdateRunningStatusPort updateRunningStatusPort;

    @InjectMocks
    private StartRunningHandler handler;

    @Test
    @DisplayName("첫 시작이면 방은 STARTED, 본인만 RUNNING으로 저장하고 방 번호 · 목표 거리를 돌려준다")
    void firstStart() {
        // given
        RunningRoom room = room(RunningRoomStatus.MATCHED, pastStartAt(), 5000,
                active(301, USER_A, RunningPlayerStatus.JOINED), active(302, USER_B, RunningPlayerStatus.JOINED));
        givenRoom(room);

        // when
        StartRunningResult result = handler.handle(COMMAND);

        // then
        assertThat(result).isEqualTo(new StartRunningResult(ROOM_ID, 5000));
        ArgumentCaptor<RoomPlayer> saved = ArgumentCaptor.forClass(RoomPlayer.class);
        verify(updateRunningStatusPort).updateStatus(any(RunningRoom.class), saved.capture());
        assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
        assertThat(saved.getValue().getRunningPlayerId().value()).isEqualTo(301L);
        assertThat(saved.getValue().getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
        assertThat(room.activePlayerOf(new UserId(USER_B)).orElseThrow().getStatus())
                .isEqualTo(RunningPlayerStatus.JOINED);
    }

    @Test
    @DisplayName("다시 붙기면 방 · 참가자가 그대로고 같은 결과를 돌려준다")
    void reconnect() {
        // given
        RunningRoom room = room(RunningRoomStatus.STARTED, pastStartAt(), 5000,
                active(301, USER_A, RunningPlayerStatus.RUNNING));
        givenRoom(room);

        // when
        StartRunningResult result = handler.handle(COMMAND);

        // then
        assertThat(result).isEqualTo(new StartRunningResult(ROOM_ID, 5000));
        assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
        assertThat(room.getPlayers().get(0).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
    }

    @Test
    @DisplayName("목표 없는 솔로는 목표 거리가 비어 있다")
    void soloWithoutTarget() {
        // given
        RunningRoom room = RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.SOLO)
                .startAt(pastStartAt())
                .currentPlayerCount(1)
                .maxPlayerCount(1)
                .players(List.of(active(301, USER_A, RunningPlayerStatus.JOINED)))
                .build();
        givenRoom(room);

        // when
        StartRunningResult result = handler.handle(COMMAND);

        // then
        assertThat(result).isEqualTo(new StartRunningResult(ROOM_ID, null));
    }

    @Test
    @DisplayName("방 확정이 아직 닿지 않은 방이면 RUNNING_SESSION_UNAVAILABLE이고 아무것도 저장하지 않는다")
    void unknownRoom() {
        // given
        given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.empty());

        // when & then -> 앱이 잠시 뒤 다시 보낸다(D-98)
        assertThatThrownBy(() -> handler.handle(COMMAND)).isInstanceOf(RunningSessionUnavailableException.class);
        verify(updateRunningStatusPort, never()).updateStatus(any(), any());
    }

    @Test
    @DisplayName("방에 없는 사용자는 NOT_ROOM_PLAYER다")
    void notPlayer() {
        // given
        givenRoom(room(RunningRoomStatus.MATCHED, pastStartAt(), 5000,
                active(302, USER_B, RunningPlayerStatus.JOINED)));

        // when & then
        assertThatThrownBy(() -> handler.handle(COMMAND)).isInstanceOf(NotRoomPlayerException.class);
        verify(updateRunningStatusPort, never()).updateStatus(any(), any());
    }

    @Test
    @DisplayName("이미 나간 참가자는 돌아오지 못해 NOT_ROOM_PLAYER다")
    void leftPlayer() {
        // given
        PlayerDraft left = new PlayerDraft(301L, USER_A, RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null, null,
                RunningPlayerEndReason.LEFT_AFTER_CONFIRM, null, LocalDateTime.now().minusMinutes(5));
        givenRoom(room(RunningRoomStatus.MATCHED, pastStartAt(), 5000,
                left, active(302, USER_B, RunningPlayerStatus.JOINED)));

        // when & then
        assertThatThrownBy(() -> handler.handle(COMMAND)).isInstanceOf(NotRoomPlayerException.class);
        verify(updateRunningStatusPort, never()).updateStatus(any(), any());
    }

    @Test
    @DisplayName("시작 시각 전이면 INVALID_ROOM_STATE다")
    void beforeStartAt() {
        // given
        RunningRoom room = room(RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(5), 5000,
                active(301, USER_A, RunningPlayerStatus.JOINED));
        givenRoom(room);

        // when & then
        assertThatThrownBy(() -> handler.handle(COMMAND)).isInstanceOf(RunningNotStartableException.class);
        assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
        verify(updateRunningStatusPort, never()).updateStatus(any(), any());
    }

    @Test
    @DisplayName("끝난 방은 INVALID_ROOM_STATE다")
    void finishedRoom() {
        // given
        LocalDateTime startAt = pastStartAt();
        RunningRoom room = RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.MATCH)
                .status(RunningRoomStatus.FINISHED)
                .startAt(startAt)
                .matchingClosedAt(startAt.minusMinutes(10))
                .forceFinishAt(startAt.plusHours(6))
                .closeAt(startAt.plusMinutes(30))
                .targetDistance(5000)
                .currentPlayerCount(1)
                .maxPlayerCount(4)
                .players(List.of(active(301, USER_A, RunningPlayerStatus.RUNNING)))
                .build();
        givenRoom(room);

        // when & then
        assertThatThrownBy(() -> handler.handle(COMMAND)).isInstanceOf(RunningNotStartableException.class);
        verify(updateRunningStatusPort, never()).updateStatus(any(), any());
    }

    @Test
    @DisplayName("끝나지 않았는데 이탈 상태인 어긋난 참가는 INVALID_ROOM_STATE다")
    void inconsistentPlayer() {
        // given
        givenRoom(room(RunningRoomStatus.STARTED, pastStartAt(), 5000,
                active(301, USER_A, RunningPlayerStatus.RUNNING_LEFT_PENALTY)));

        // when & then -> 도메인 예외(500)가 아니라 오류 코드로 거른다
        assertThatThrownBy(() -> handler.handle(COMMAND)).isInstanceOf(RunningNotStartableException.class);
        verify(updateRunningStatusPort, never()).updateStatus(any(), any());
    }

    private void givenRoom(RunningRoom room) {
        given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room));
    }

    private static LocalDateTime pastStartAt() {
        return LocalDateTime.now().minusMinutes(1);
    }

    private static PlayerDraft active(long id, UUID userId, RunningPlayerStatus status) {
        return new PlayerDraft(id, userId, status, "완두콩", null, new BigDecimal("68.5"), null, null, null);
    }

    private static RunningRoom room(RunningRoomStatus status, LocalDateTime startAt, Integer targetDistance,
                                    PlayerDraft... players) {
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.MATCH)
                .status(status)
                .startAt(startAt)
                .matchingClosedAt(startAt.minusMinutes(10))
                .forceFinishAt(startAt.plusHours(6))
                .targetDistance(targetDistance)
                .currentPlayerCount((int) Arrays.stream(players).filter(p -> p.deletedAt() == null).count())
                .maxPlayerCount(4)
                .leaveCooldownSeconds(1200)
                .earlyFinishCooldownSeconds(1200)
                .players(List.of(players))
                .build();
    }
}
