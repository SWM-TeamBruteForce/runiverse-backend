package com.runiverse.running_service.unit_test.match.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.match.command.stream.MatchStreamCloseRequestedEvent;
import com.runiverse.running_service.application.match.common.AccountDeletionMatchLeaver;
import com.runiverse.running_service.application.match.common.MatchProperties;
import com.runiverse.running_service.application.match.common.MatchRoomChangedEvent;
import com.runiverse.running_service.application.match.common.RoomChatPresenceWriter;
import com.runiverse.running_service.application.match.common.RoomInfoAssembler;
import com.runiverse.running_service.application.match.port.out.LoadMatchPlayersPort;
import com.runiverse.running_service.application.match.port.out.LoadMatchRoomPort;
import com.runiverse.running_service.application.match.port.out.LockMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.LockMatchRoomPort;
import com.runiverse.running_service.application.match.port.out.MatchPlayer;
import com.runiverse.running_service.application.match.port.out.MatchStreamEvent;
import com.runiverse.running_service.application.match.port.out.RoomInfo;
import com.runiverse.running_service.application.match.port.out.UpdateMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.UpdateMatchRoomPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.RunningPlayer;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.RunningRoom.SessionDraft;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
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
@DisplayName("세션 엔진 탈퇴 접수의 매칭 나가기 단위 테스트")
class AccountDeletionMatchLeaverTest {

    private static final UUID USER_ID = UuidCreator.getTimeOrderedEpoch();
    private static final long PLAYER_ID = 7L;
    private static final long ROOM_ID = 125L;
    private static final int AVG_PACE = 360;
    private static final int TARGET_DISTANCE = 5_000;
    // 마감은 시작 10분 전이다 — 제재 판정이 이 값을 본다
    private static final MatchProperties MATCH_PROPERTIES = new MatchProperties(
            Duration.ofMinutes(10), Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofHours(6),
            10, Duration.ofMinutes(20),
            LocalTime.of(18, 0), LocalTime.of(22, 0), Duration.ofMinutes(30), List.of(3_000, 5_000, 10_000));
    // 조립 결과는 이 테스트의 주제가 아니다 — 발행 여부만 본다
    private static final RoomInfo ROOM_INFO = new RoomInfo(
            ROOM_ID, RunningRoomType.MATCH, RunningRoomStatus.MATCHING, LocalDateTime.now().plusHours(2),
            LocalDateTime.now().plusHours(1), TARGET_DISTANCE, AVG_PACE, List.of(), List.of());

    @Mock
    private LockMatchApplicationPort lockMatchApplicationPort;
    @Mock
    private LoadMatchRoomPort loadMatchRoomPort;
    @Mock
    private LockMatchRoomPort lockMatchRoomPort;
    @Mock
    private LoadMatchPlayersPort loadMatchPlayersPort;
    @Mock
    private UpdateMatchApplicationPort updateMatchApplicationPort;
    @Mock
    private UpdateMatchRoomPort updateMatchRoomPort;
    @Mock
    private RoomInfoAssembler roomInfoAssembler;
    @Mock
    private RoomChatPresenceWriter roomChatPresenceWriter;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private AccountDeletionMatchLeaver leaver;

    @BeforeEach
    void setUp() {
        leaver = new AccountDeletionMatchLeaver(
                lockMatchApplicationPort, loadMatchRoomPort, lockMatchRoomPort, loadMatchPlayersPort,
                updateMatchApplicationPort, updateMatchRoomPort, MATCH_PROPERTIES, roomInfoAssembler,
                roomChatPresenceWriter, eventPublisher);
    }

    @Test
    @DisplayName("활성 신청이 없어도 매칭 스트림 종료는 요청한다")
    void requestsStreamCloseWithoutActiveApplication() {
        // given -> 탈퇴자 대부분이 이 경우다
        given(lockMatchApplicationPort.lockActive(new UserId(USER_ID))).willReturn(Optional.empty());

        // when
        leaver.leaveIfMatching(new UserId(USER_ID));

        // then -> 스트림은 커밋 뒤에 닫힌다
        verify(eventPublisher).publishEvent(new MatchStreamCloseRequestedEvent(new UserId(USER_ID)));
        verifyNoInteractions(loadMatchRoomPort, lockMatchRoomPort, updateMatchApplicationPort, updateMatchRoomPort);
    }

    @ParameterizedTest
    @EnumSource(value = RunningRoomStatus.class, names = {"MATCHED", "STARTED"})
    @DisplayName("확정된 방은 세션 몫이라 건드리지 않는다")
    void skipsConfirmedRoom(RunningRoomStatus status) {
        // given -> 확정 때 세션에 넘어갔다. 정리 요청(14-5)으로 세션이 정리한다
        givenActiveApplication(room(status, 2, LocalDateTime.now().plusHours(2)));

        // when
        leaver.leaveIfMatching(new UserId(USER_ID));

        // then
        verifyNoInteractions(updateMatchApplicationPort, updateMatchRoomPort, roomChatPresenceWriter);
        verify(eventPublisher, never()).publishEvent(any(MatchRoomChangedEvent.class));
    }

    @Test
    @DisplayName("모집 중인 방이면 신청을 지우지 않고 대기 취소처럼 닫는다")
    void leavesMatchingRoomLikeCancel() {
        // given -> 마감 전이다. 신청 이력은 통계로 남긴다(erd)
        givenActiveApplication(room(RunningRoomStatus.MATCHING, 2, LocalDateTime.now().plusHours(2)));
        given(roomInfoAssembler.assemble(any(RunningRoom.class))).willReturn(ROOM_INFO);

        // when
        leaver.leaveIfMatching(new UserId(USER_ID));

        // then
        RunningPlayer player = updatedPlayer();
        assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY);
        assertThat(player.getDeletedAt()).isPresent();
        assertThat(updatedRoom().getPlayerCount().current()).isOne();
    }

    @Test
    @DisplayName("마감이 지난 2인 이상 매칭 방이면 제재 사유로 남긴다")
    void recordsPenaltyAfterClose() {
        // given -> 시작 5분 전이라 마감(10분 전)이 지났지만 마감 작업이 아직 돌지 않았다
        givenActiveApplication(room(RunningRoomStatus.MATCHING, 2, LocalDateTime.now().plusMinutes(5)));
        given(roomInfoAssembler.assemble(any(RunningRoom.class))).willReturn(ROOM_INFO);

        // when
        leaver.leaveIfMatching(new UserId(USER_ID));

        // then -> 사유는 취소와 같게 남긴다. 쿨다운은 막을 다음 신청이 없어 포트조차 없다
        assertThat(updatedPlayer().getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
    }

    @Test
    @DisplayName("남은 참가자로 평균 페이스를 다시 낸다")
    void recalculatesAvgPaceWithRemainingPlayers() {
        // given -> 나가는 사람의 세션은 아직 조회에 잡힌다
        givenActiveApplication(room(RunningRoomStatus.MATCHING, 2, LocalDateTime.now().plusHours(2)));
        given(loadMatchPlayersPort.loadPlayers(new RunningRoomId(ROOM_ID))).willReturn(List.of(
                new MatchPlayer(USER_ID, 300), new MatchPlayer(UuidCreator.getTimeOrderedEpoch(), 420)));
        given(roomInfoAssembler.assemble(any(RunningRoom.class))).willReturn(ROOM_INFO);

        // when
        leaver.leaveIfMatching(new UserId(USER_ID));

        // then
        assertThat(updatedRoom().getAvgPace())
                .hasValueSatisfying(pace -> assertThat(pace.secondsPerKm()).isEqualTo(420));
    }

    @Test
    @DisplayName("채팅에 나간 줄을 남기고 남은 참가자에게 알린다")
    void writesLeftLineAndNotifiesRemaining() {
        // given
        givenActiveApplication(room(RunningRoomStatus.MATCHING, 2, LocalDateTime.now().plusHours(2)));
        given(roomInfoAssembler.assemble(any(RunningRoom.class))).willReturn(ROOM_INFO);

        // when
        leaver.leaveIfMatching(new UserId(USER_ID));

        // then
        verify(roomChatPresenceWriter).left(any(RunningRoom.class), eq(new UserId(USER_ID)));
        verify(eventPublisher).publishEvent(new MatchRoomChangedEvent(MatchStreamEvent.updated(ROOM_INFO)));
    }

    @Test
    @DisplayName("혼자였던 방은 취소되고 알릴 사람이 없다")
    void cancelsRoomWhenLastPlayerLeaves() {
        // given
        givenActiveApplication(room(RunningRoomStatus.MATCHING, 1, LocalDateTime.now().plusHours(2)));

        // when
        leaver.leaveIfMatching(new UserId(USER_ID));

        // then
        RunningRoom updated = updatedRoom();
        assertThat(updated.getPlayerCount().current()).isZero();
        assertThat(updated.getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
        verify(eventPublisher, never()).publishEvent(any(MatchRoomChangedEvent.class));
    }

    private void givenActiveApplication(RunningRoom room) {
        given(lockMatchApplicationPort.lockActive(new UserId(USER_ID))).willReturn(Optional.of(player()));
        given(loadMatchRoomPort.findAssignedRoom(new UserId(USER_ID)))
                .willReturn(Optional.of(new RunningRoomId(ROOM_ID)));
        given(lockMatchRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room));
    }

    private RunningRoom updatedRoom() {
        ArgumentCaptor<RunningRoom> captor = ArgumentCaptor.forClass(RunningRoom.class);
        verify(updateMatchRoomPort).update(captor.capture());
        return captor.getValue();
    }

    private RunningPlayer updatedPlayer() {
        ArgumentCaptor<RunningPlayer> captor = ArgumentCaptor.forClass(RunningPlayer.class);
        verify(updateMatchApplicationPort).update(captor.capture());
        return captor.getValue();
    }

    private static RunningPlayer player() {
        return RunningPlayer.builder()
                .runningPlayerId(PLAYER_ID)
                .userId(USER_ID)
                .status(RunningPlayerStatus.JOINED)
                .avgPace(AVG_PACE)
                .targetDistance(TARGET_DISTANCE)
                .startAt(LocalDateTime.now().plusHours(2))
                .build();
    }

    // 나 말고 나머지 인원은 다른 유저의 세션으로 채운다 — 세션 키가 유저다
    private static RunningRoom room(RunningRoomStatus status, int currentPlayerCount, LocalDateTime startAt) {
        List<SessionDraft> sessions = new ArrayList<>();
        sessions.add(new SessionDraft(new UserId(USER_ID), new RunningPlayerId(PLAYER_ID), 0, true));
        for (int i = 1; i < currentPlayerCount; i++) {
            sessions.add(new SessionDraft(
                    new UserId(UuidCreator.getTimeOrderedEpoch()), new RunningPlayerId(PLAYER_ID + i), 0, true));
        }
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.MATCH)
                .status(status)
                .startAt(startAt)
                .targetDistance(TARGET_DISTANCE)
                .avgPace(AVG_PACE)
                .currentPlayerCount(currentPlayerCount)
                .maxPlayerCount(4)
                .sessions(sessions)
                .build();
    }
}
