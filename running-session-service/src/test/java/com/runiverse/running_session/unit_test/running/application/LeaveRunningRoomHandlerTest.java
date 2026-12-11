package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.leave.LeaveRunningRoomCommand;
import com.runiverse.running_session.application.running.command.leave.LeaveRunningRoomHandler;
import com.runiverse.running_session.application.running.common.RunningComboArchiver;
import com.runiverse.running_session.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_session.application.running.exception.RunningLeaveUnavailableException;
import com.runiverse.running_session.application.running.exception.RunningNotLeavableException;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.port.out.LeaveRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishParticipantResultPort;
import com.runiverse.running_session.application.running.port.out.PublishRunningMembersPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("확정 뒤 이탈 단위 테스트")
class LeaveRunningRoomHandlerTest {

    private static final long ROOM_ID = 125L;
    private static final UUID CHULSU = UUID.fromString("01a0f2d4-6180-7000-8000-446655440031");
    private static final UUID YOUNGHEE = UUID.fromString("01a0f2d4-6180-7000-8000-446655440032");

    @Mock
    private LockRunningRoomPort lockRunningRoomPort;
    @Mock
    private LeaveRunningPlayerPort leaveRunningPlayerPort;
    @Mock
    private PublishParticipantResultPort publishParticipantResultPort;
    @Mock
    private PublishRunningMembersPort publishRunningMembersPort;
    @Mock
    private RunningComboArchiver runningComboArchiver;

    private LeaveRunningRoomHandler handler;

    @BeforeEach
    void setUp() {
        handler = new LeaveRunningRoomHandler(lockRunningRoomPort, leaveRunningPlayerPort,
                publishParticipantResultPort, publishRunningMembersPort, runningComboArchiver);
    }

    @Test
    @DisplayName("2인 매칭 방에서 나가면 제재 이탈로 저장하고 결과를 보낸 뒤 남은 사람에게 멤버 변화를 알린다")
    void leavesAndNotifiesRemaining() {
        // given
        givenRoom(room(RunningRoomType.MATCH, RunningRoomStatus.MATCHED, 2,
                active(301, CHULSU, RunningPlayerStatus.JOINED), active(302, YOUNGHEE, RunningPlayerStatus.JOINED)));

        // when
        handler.handle(new LeaveRunningRoomCommand(YOUNGHEE, ROOM_ID));

        // then -> 방을 바꾼 뒤 결과를 쓴다. 트랜잭션이 없는 테스트라 알림은 바로 나간다
        ArgumentCaptor<RoomPlayer> left = ArgumentCaptor.forClass(RoomPlayer.class);
        InOrder inOrder = inOrder(leaveRunningPlayerPort, publishParticipantResultPort, publishRunningMembersPort);
        inOrder.verify(leaveRunningPlayerPort).leave(any(), left.capture());
        ArgumentCaptor<ParticipantResult> result = ArgumentCaptor.forClass(ParticipantResult.class);
        inOrder.verify(publishParticipantResultPort).publish(result.capture());
        inOrder.verify(publishRunningMembersPort).publish(ROOM_ID);
        assertThat(left.getValue().getUserId()).isEqualTo(new UserId(YOUNGHEE));
        assertThat(left.getValue().getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
        assertThat(left.getValue().getEndReason()).contains(RunningPlayerEndReason.LEFT_AFTER_CONFIRM);
        assertThat(result.getValue().player()).isSameAs(left.getValue());
        assertThat(result.getValue().record()).isEmpty();
        assertThat(result.getValue().room().getPlayerCount().current()).isEqualTo(1);
        assertThat(result.getValue().room().getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
        verifyNoInteractions(runningComboArchiver);
    }

    @Test
    @DisplayName("마지막 사람이 나가면 방이 취소로 닫혀 결과에 실리고, 콤보는 지우며 알릴 사람이 없다")
    void lastOneCancelsRoom() {
        // given -> 혼자 달리기를 열고 시작하지 않았다
        givenRoom(room(RunningRoomType.SOLO, RunningRoomStatus.MATCHED, 1,
                active(301, CHULSU, RunningPlayerStatus.JOINED)));

        // when
        handler.handle(new LeaveRunningRoomCommand(CHULSU, ROOM_ID));

        // then
        ArgumentCaptor<ParticipantResult> result = ArgumentCaptor.forClass(ParticipantResult.class);
        verify(publishParticipantResultPort).publish(result.capture());
        assertThat(result.getValue().player().getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY);
        assertThat(result.getValue().room().getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
        assertThat(result.getValue().room().getCloseAt()).isPresent();
        verify(runningComboArchiver).discardAfterCommit(ROOM_ID);
        verifyNoInteractions(publishRunningMembersPort);
    }

    @Test
    @DisplayName("뛰는 사람은 RUNNING_LEAVE_UNAVAILABLE로 거절하고 아무것도 바꾸지 않는다 — 끝내기로 그만둔다")
    void rejectsRunner() {
        // given
        givenRoom(room(RunningRoomType.MATCH, RunningRoomStatus.STARTED, 2,
                active(301, CHULSU, RunningPlayerStatus.RUNNING), active(302, YOUNGHEE, RunningPlayerStatus.JOINED)));

        // when & then
        assertThatThrownBy(() -> handler.handle(new LeaveRunningRoomCommand(CHULSU, ROOM_ID)))
                .isInstanceOf(RunningLeaveUnavailableException.class);
        verifyNoInteractions(leaveRunningPlayerPort, publishParticipantResultPort, publishRunningMembersPort);
    }

    @Test
    @DisplayName("이미 나간 사람이 다시 보내면 NOT_ROOM_PLAYER다")
    void rejectsRepeatedLeave() {
        // given
        givenRoom(room(RunningRoomType.MATCH, RunningRoomStatus.MATCHED, 1,
                active(301, CHULSU, RunningPlayerStatus.JOINED), left(302, YOUNGHEE)));

        // when & then
        assertThatThrownBy(() -> handler.handle(new LeaveRunningRoomCommand(YOUNGHEE, ROOM_ID)))
                .isInstanceOf(NotRoomPlayerException.class);
        verify(leaveRunningPlayerPort, never()).leave(any(), any());
    }

    @Test
    @DisplayName("닫힌 방은 INVALID_ROOM_STATE다")
    void rejectsClosedRoom() {
        // given -> 강제 종료 정리 전 잠깐 JOINED가 남은 닫힌 방
        RunningRoom closed = RunningRoom.builder()
                .runningRoomId(ROOM_ID).type(RunningRoomType.MATCH).status(RunningRoomStatus.FINISHED)
                .startAt(LocalDateTime.now().minusHours(1)).matchingClosedAt(LocalDateTime.now().minusHours(1).minusMinutes(10))
                .forceFinishAt(LocalDateTime.now().plusHours(5)).closeAt(LocalDateTime.now().minusMinutes(1))
                .targetDistance(5000).currentPlayerCount(2).maxPlayerCount(4)
                .leaveCooldownSeconds(1200).earlyFinishCooldownSeconds(1200)
                .players(List.of(active(302, YOUNGHEE, RunningPlayerStatus.JOINED)))
                .build();
        givenRoom(closed);

        // when & then
        assertThatThrownBy(() -> handler.handle(new LeaveRunningRoomCommand(YOUNGHEE, ROOM_ID)))
                .isInstanceOf(RunningNotLeavableException.class);
    }

    @Test
    @DisplayName("방 확정이 아직 닿지 않았으면 RUNNING_SESSION_UNAVAILABLE이다 — 앱이 잠시 뒤 다시 보낸다")
    void rejectsUnknownRoom() {
        // given
        given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.empty());

        // when & then
        assertThatThrownBy(() -> handler.handle(new LeaveRunningRoomCommand(YOUNGHEE, ROOM_ID)))
                .isInstanceOf(RunningSessionUnavailableException.class);
    }

    private void givenRoom(RunningRoom room) {
        given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room));
    }

    private static PlayerDraft active(long id, UUID userId, RunningPlayerStatus status) {
        return new PlayerDraft(id, userId, status, "완두콩", null, new BigDecimal("68.5"), null, null, null);
    }

    private static PlayerDraft left(long id, UUID userId) {
        return new PlayerDraft(id, userId, RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null, null,
                RunningPlayerEndReason.LEFT_AFTER_CONFIRM, LocalDateTime.now().plusMinutes(20),
                LocalDateTime.now().minusMinutes(1));
    }

    private static RunningRoom room(RunningRoomType type, RunningRoomStatus status, int currentPlayerCount,
                                    PlayerDraft... players) {
        boolean solo = type == RunningRoomType.SOLO;
        LocalDateTime startAt = status == RunningRoomStatus.MATCHED && !solo
                ? LocalDateTime.now().plusMinutes(5) : LocalDateTime.now().minusMinutes(5);
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(type)
                .status(status)
                .startAt(startAt)
                .matchingClosedAt(solo ? null : startAt.minusMinutes(10))
                .forceFinishAt(solo ? null : startAt.plusHours(6))
                .targetDistance(solo ? null : 5000)
                .currentPlayerCount(currentPlayerCount)
                .maxPlayerCount(solo ? 1 : 4)
                .leaveCooldownSeconds(1200)
                .earlyFinishCooldownSeconds(1200)
                .players(List.of(players))
                .build();
    }
}
