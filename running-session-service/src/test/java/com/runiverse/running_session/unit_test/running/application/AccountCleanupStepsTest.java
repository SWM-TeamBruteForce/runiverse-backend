package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_session.application.running.command.accountcleanup.AccountCleanupSteps;
import com.runiverse.running_session.application.running.command.accountcleanup.CleanUpAccountCommand;
import com.runiverse.running_session.application.running.common.RunningComboArchiver;
import com.runiverse.running_session.application.running.port.out.LeaveRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.LoadRoomsOfActivePlayerPort;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishAccountCleanupCompletedPort;
import com.runiverse.running_session.application.running.port.out.PublishAccountConnectionClosePort;
import com.runiverse.running_session.application.running.port.out.PublishRunningMembersPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 정리 단계 단위 테스트")
class AccountCleanupStepsTest {

    private static final UUID SAGA = UUID.fromString("01a0f2d5-0000-7000-8000-000000000d01");
    private static final UUID CHULSU = UUID.fromString("01a0f2d4-6180-7000-8000-446655440031");
    private static final UUID YOUNGHEE = UUID.fromString("01a0f2d4-6180-7000-8000-446655440032");

    @Mock
    private RecordInboxEventPort recordInboxEventPort;
    @Mock
    private LoadRoomsOfActivePlayerPort loadRoomsOfActivePlayerPort;
    @Mock
    private LeaveRunningPlayerPort leaveRunningPlayerPort;
    @Mock
    private PublishAccountCleanupCompletedPort publishAccountCleanupCompletedPort;
    @Mock
    private PublishAccountConnectionClosePort publishAccountConnectionClosePort;
    @Mock
    private PublishRunningMembersPort publishRunningMembersPort;
    @Mock
    private RunningComboArchiver runningComboArchiver;

    private AccountCleanupSteps steps;

    @BeforeEach
    void setUp() {
        steps = new AccountCleanupSteps(recordInboxEventPort, loadRoomsOfActivePlayerPort, leaveRunningPlayerPort,
                publishAccountCleanupCompletedPort, publishAccountConnectionClosePort, publishRunningMembersPort,
                runningComboArchiver);
    }

    @Test
    @DisplayName("inbox에 처음 적힌 메시지만 처리한다 — 키는 사용자다")
    void recordsInboxByUser() {
        // given
        CleanUpAccountCommand command = new CleanUpAccountCommand(
                "test.account-cleanup.requested", "evt-1", SAGA, YOUNGHEE, "{}");
        given(recordInboxEventPort.recordIfAbsent("test.account-cleanup.requested", "evt-1",
                YOUNGHEE.toString(), "{}")).willReturn(false);

        // when & then
        assertThat(steps.recordIfFirst(command)).isFalse();
    }

    @Test
    @DisplayName("끝나지 않은 참가가 없으면 결과 없는 정리 완료만 쓰고 닫을 연결도 없다")
    void completesWithoutParticipation() {
        // given
        given(loadRoomsOfActivePlayerPort.loadForUpdate(new UserId(YOUNGHEE))).willReturn(List.of());

        // when
        Optional<Long> running = steps.leaveOrFindRunning(SAGA, YOUNGHEE);

        // then
        assertThat(running).isEmpty();
        verify(publishAccountCleanupCompletedPort).publish(SAGA, YOUNGHEE, Optional.empty());
        verifyNoInteractions(leaveRunningPlayerPort, publishAccountConnectionClosePort, publishRunningMembersPort);
    }

    @Test
    @DisplayName("시작 전 참가는 이탈로 끝내고 그 결과를 정리 완료에 실은 뒤 연결을 닫고 남은 사람에게 알린다")
    void leavesJoinedPlayer() {
        // given
        RunningRoom room = room(125L, RunningRoomType.MATCH, RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(5),
                active(301, CHULSU, RunningPlayerStatus.JOINED), active(302, YOUNGHEE, RunningPlayerStatus.JOINED));
        given(loadRoomsOfActivePlayerPort.loadForUpdate(new UserId(YOUNGHEE))).willReturn(List.of(room));

        // when
        Optional<Long> running = steps.leaveOrFindRunning(SAGA, YOUNGHEE);

        // then -> 결과는 참가자 결과가 아니라 정리 완료에만 싣는다(D-91). 쿨다운은 없다
        assertThat(running).isEmpty();
        ArgumentCaptor<RoomPlayer> left = ArgumentCaptor.forClass(RoomPlayer.class);
        verify(leaveRunningPlayerPort).leave(eq(room), left.capture());
        assertThat(left.getValue().getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
        assertThat(left.getValue().getEndReason()).contains(RunningPlayerEndReason.ACCOUNT_DELETION);
        assertThat(left.getValue().getCooldownUntil()).isEmpty();
        ArgumentCaptor<Optional<ParticipantResult>> result = resultCaptor();
        verify(publishAccountCleanupCompletedPort).publish(eq(SAGA), eq(YOUNGHEE), result.capture());
        assertThat(result.getValue()).hasValueSatisfying(settled -> {
            assertThat(settled.player()).isSameAs(left.getValue());
            assertThat(settled.record()).isEmpty();
            assertThat(settled.room().getPlayerCount().current()).isEqualTo(1);
        });
        verify(publishAccountConnectionClosePort).publish(125L, YOUNGHEE);
        verify(publishRunningMembersPort).publish(125L);
        verifyNoInteractions(runningComboArchiver);
    }

    @Test
    @DisplayName("혼자 남은 참가가 나가면 방이 취소로 닫혀 결과에 실리고 콤보를 지운다")
    void lastOneCancelsRoom() {
        // given
        RunningRoom room = room(125L, RunningRoomType.SOLO, RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(5),
                active(301, YOUNGHEE, RunningPlayerStatus.JOINED));
        given(loadRoomsOfActivePlayerPort.loadForUpdate(new UserId(YOUNGHEE))).willReturn(List.of(room));

        // when
        steps.leaveOrFindRunning(SAGA, YOUNGHEE);

        // then
        ArgumentCaptor<Optional<ParticipantResult>> result = resultCaptor();
        verify(publishAccountCleanupCompletedPort).publish(eq(SAGA), eq(YOUNGHEE), result.capture());
        assertThat(result.getValue()).hasValueSatisfying(settled ->
                assertThat(settled.room().getStatus()).isEqualTo(RunningRoomStatus.CANCELLED));
        verify(runningComboArchiver).discardAfterCommit(125L);
        verifyNoInteractions(publishRunningMembersPort);
    }

    @Test
    @DisplayName("뛰는 참가면 아무것도 바꾸지 않고 방 번호를 돌려준다 — 연결은 닫는다")
    void findsRunningPlayer() {
        // given
        RunningRoom room = room(125L, RunningRoomType.MATCH, RunningRoomStatus.STARTED, LocalDateTime.now().minusMinutes(5),
                active(301, CHULSU, RunningPlayerStatus.RUNNING), active(302, YOUNGHEE, RunningPlayerStatus.RUNNING));
        given(loadRoomsOfActivePlayerPort.loadForUpdate(new UserId(YOUNGHEE))).willReturn(List.of(room));

        // when
        Optional<Long> running = steps.leaveOrFindRunning(SAGA, YOUNGHEE);

        // then
        assertThat(running).contains(125L);
        verify(publishAccountConnectionClosePort).publish(125L, YOUNGHEE);
        verifyNoInteractions(leaveRunningPlayerPort, publishAccountCleanupCompletedPort, publishRunningMembersPort);
    }

    @Test
    @DisplayName("참가가 둘이면 시작 시각이 이른 하나만 정리하고 연결은 두 방 모두에서 닫는다")
    void settlesEarliestOnly() {
        // given -> 정상이면 생기지 않는다. 늦은 쪽은 메인이 다시 보낸 요청이 정리한다(D-93)
        RunningRoom later = room(130L, RunningRoomType.MATCH, RunningRoomStatus.MATCHED, LocalDateTime.now().plusHours(2),
                active(401, CHULSU, RunningPlayerStatus.JOINED), active(402, YOUNGHEE, RunningPlayerStatus.JOINED));
        RunningRoom earlier = room(125L, RunningRoomType.MATCH, RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(5),
                active(301, CHULSU, RunningPlayerStatus.JOINED), active(302, YOUNGHEE, RunningPlayerStatus.JOINED));
        given(loadRoomsOfActivePlayerPort.loadForUpdate(new UserId(YOUNGHEE))).willReturn(List.of(later, earlier));

        // when
        steps.leaveOrFindRunning(SAGA, YOUNGHEE);

        // then
        verify(leaveRunningPlayerPort).leave(eq(earlier), any());
        verify(leaveRunningPlayerPort, never()).leave(eq(later), any());
        assertThat(later.activePlayerOf(new UserId(YOUNGHEE))).isPresent();
        verify(publishAccountConnectionClosePort).publish(125L, YOUNGHEE);
        verify(publishAccountConnectionClosePort).publish(130L, YOUNGHEE);
    }

    @Test
    @DisplayName("다른 종료가 먼저 끝냈으면 결과 없는 정리 완료를 쓴다")
    void completesWithoutResult() {
        // when
        steps.completeWithoutResult(SAGA, YOUNGHEE);

        // then
        verify(publishAccountCleanupCompletedPort).publish(SAGA, YOUNGHEE, Optional.empty());
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<Optional<ParticipantResult>> resultCaptor() {
        return ArgumentCaptor.forClass(Optional.class);
    }

    private static PlayerDraft active(long id, UUID userId, RunningPlayerStatus status) {
        return new PlayerDraft(id, userId, status, "완두콩", null, new BigDecimal("68.5"), null, null, null);
    }

    private static RunningRoom room(long roomId, RunningRoomType type, RunningRoomStatus status, LocalDateTime startAt,
                                    PlayerDraft... players) {
        boolean solo = type == RunningRoomType.SOLO;
        return RunningRoom.builder()
                .runningRoomId(roomId)
                .type(type)
                .status(status)
                .startAt(startAt)
                .matchingClosedAt(solo ? null : startAt.minusMinutes(10))
                .forceFinishAt(solo ? null : startAt.plusHours(6))
                .targetDistance(solo ? null : 5000)
                .currentPlayerCount(players.length)
                .maxPlayerCount(solo ? 1 : 4)
                .leaveCooldownSeconds(1200)
                .earlyFinishCooldownSeconds(1200)
                .players(List.of(players))
                .build();
    }
}
