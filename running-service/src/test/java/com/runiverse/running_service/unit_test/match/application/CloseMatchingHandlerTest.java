package com.runiverse.running_service.unit_test.match.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.common.port.out.CancelScheduledJobsPort;
import com.runiverse.running_service.application.match.command.close.CloseMatchingCommand;
import com.runiverse.running_service.application.match.command.close.CloseMatchingHandler;
import com.runiverse.running_service.application.match.common.MatchPushRequester;
import com.runiverse.running_service.application.match.common.MatchRoomChangedEvent;
import com.runiverse.running_service.application.match.common.RoomInfoAssembler;
import com.runiverse.running_service.application.match.port.out.LockMatchRoomPort;
import com.runiverse.running_service.application.match.port.out.MatchEventType;
import com.runiverse.running_service.application.match.port.out.MatchStreamEvent;
import com.runiverse.running_service.application.match.port.out.RoomInfo;
import com.runiverse.running_service.application.match.port.out.UpdateMatchRoomPort;
import com.runiverse.running_service.application.running.common.RoomConfirmedPublisher;
import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.room.RunningRoom.SessionDraft;
import com.runiverse.running_service.domain.running.engine.vo.RunningEngine;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("모집 마감 확정 단위 테스트")
class CloseMatchingHandlerTest {

    private static final long ROOM_ID = 125L;
    private static final int AVG_PACE = 360;
    private static final int TARGET_DISTANCE = 5_000;
    // 조립 결과는 이 테스트의 주제가 아니다 — 어떤 이벤트로 나가는지만 본다
    private static final RoomInfo ROOM_INFO = new RoomInfo(
            ROOM_ID, RunningRoomType.MATCH, RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(10),
            LocalDateTime.now(), TARGET_DISTANCE, AVG_PACE, List.of(), List.of());

    @Mock
    private LockMatchRoomPort lockMatchRoomPort;

    @Mock
    private UpdateMatchRoomPort updateMatchRoomPort;

    @Mock
    private RoomInfoAssembler roomInfoAssembler;

    @Mock
    private MatchPushRequester matchPushRequester;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private RoomConfirmedPublisher roomConfirmedPublisher;

    @Mock
    private LoadRunningEnginePort loadRunningEnginePort;

    @Mock
    private CancelScheduledJobsPort cancelScheduledJobsPort;

    private CloseMatchingHandler closeMatchingHandler;

    @BeforeEach
    void setUp() {
        closeMatchingHandler = new CloseMatchingHandler(
                lockMatchRoomPort, updateMatchRoomPort, roomInfoAssembler, matchPushRequester, eventPublisher,
                roomConfirmedPublisher, loadRunningEnginePort, cancelScheduledJobsPort);
        // 지금 운영 기본값 — 엔진을 가르는 테스트만 세션으로 바꾼다. 확정하지 않고 빠지는 케이스도 있어 lenient다
        lenient().when(loadRunningEnginePort.load()).thenReturn(RunningEngine.LEGACY);
    }

    @Test
    @DisplayName("모집 중인 방을 확정한다")
    void closesMatchingRoom() {
        // given -> 예약이 마감 시각에 깨워서 부른다
        givenRoom(room(RunningRoomStatus.MATCHING, 3));

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        assertThat(updatedRoom().getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
    }

    @Test
    @DisplayName("확정된 순간에는 MATCH_CONFIRMED로 알린다")
    void publishesConfirmedOnClose() {
        // given -> 재연결 스냅샷(UPDATED)과 갈라야 확정 연출이 반복되지 않는다
        givenRoom(room(RunningRoomStatus.MATCHING, 3));
        given(roomInfoAssembler.assemble(any(RunningRoom.class))).willReturn(ROOM_INFO);

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verify(eventPublisher).publishEvent(new MatchRoomChangedEvent(
                MatchStreamEvent.confirmed(ROOM_INFO)));
    }

    @Test
    @DisplayName("초대 방 마감은 확정 연출 없이 INVITE_ROOM_UPDATED로만 알린다")
    void publishesUpdatedOnInviteRoomClose() {
        // given -> 초대 방의 마감은 "더 이상 초대받지 않는다"일 뿐 매칭 성사가 아니다
        RoomInfo inviteRoomInfo = new RoomInfo(
                ROOM_ID, RunningRoomType.INVITE, RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(1),
                LocalDateTime.now(), TARGET_DISTANCE, AVG_PACE, List.of(), List.of());
        givenRoom(room(RunningRoomType.INVITE, RunningRoomStatus.MATCHING, 2));
        given(roomInfoAssembler.assemble(any(RunningRoom.class))).willReturn(inviteRoomInfo);

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        assertThat(updatedRoom().getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
        ArgumentCaptor<MatchRoomChangedEvent> published = ArgumentCaptor.forClass(MatchRoomChangedEvent.class);
        verify(eventPublisher).publishEvent(published.capture());
        assertThat(published.getValue().event().type()).isEqualTo(MatchEventType.INVITE_ROOM_UPDATED);
    }

    @Test
    @DisplayName("1인 방도 인원과 무관하게 확정한다")
    void closesEvenWithSinglePlayer() {
        // given -> 인원 부족으로 인한 자동 취소는 없다. 혼자 뛴다
        givenRoom(room(RunningRoomStatus.MATCHING, 1));
        given(roomInfoAssembler.assemble(any(RunningRoom.class))).willReturn(ROOM_INFO);

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        assertThat(updatedRoom().getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
        verify(eventPublisher).publishEvent(any(MatchRoomChangedEvent.class));
    }

    @Test
    @DisplayName("이미 확정된 방은 두 번 확정하지 않는다")
    void skipsAlreadyClosedRoom() {
        // given -> 예약은 인스턴스 여럿이 들고 있고 재시도도 있어 두 번 깰 수 있다
        givenRoom(room(RunningRoomStatus.MATCHED, 3));

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then -> 상태 재확인이 곧 멱등성이다. 확정 연출이 두 번 뜨지 않는다
        verifyNoInteractions(updateMatchRoomPort, roomInfoAssembler, eventPublisher);
    }

    @Test
    @DisplayName("전원 취소로 닫힌 방은 확정하지 않는다")
    void skipsCancelledRoom() {
        // given -> 예약을 걸어둔 뒤 마지막 참가자가 나가 방이 CANCELLED가 됐다.
        //          CANCELLED는 terminal이라 되살리면 안 된다
        givenRoom(room(RunningRoomStatus.CANCELLED, 1));

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verifyNoInteractions(updateMatchRoomPort, roomInfoAssembler, eventPublisher);
    }

    @Test
    @DisplayName("매칭 방을 확정하면 남은 사람에게 확정 푸시를 요청한다")
    void requestsMatchConfirmedPush() {
        // given
        RunningRoom room = room(RunningRoomStatus.MATCHING, 3);
        givenRoom(room);

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verify(matchPushRequester).matchConfirmed(room);
    }

    @Test
    @DisplayName("초대 방 마감은 확정 푸시를 요청하지 않는다")
    void skipsPushOnInviteRoomClose() {
        // given -> 매칭 성사가 아니라 더 이상 초대받지 않을 뿐이다
        givenRoom(room(RunningRoomType.INVITE, RunningRoomStatus.MATCHING, 2));

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verifyNoInteractions(matchPushRequester);
    }

    @Test
    @DisplayName("이미 확정된 방이 다시 깨도 확정 푸시를 다시 요청하지 않는다")
    void skipsPushOnAlreadyClosedRoom() {
        // given
        givenRoom(room(RunningRoomStatus.MATCHED, 3));

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verifyNoInteractions(matchPushRequester);
    }

    @Test
    @DisplayName("방이 없으면 아무것도 하지 않는다")
    void skipsWhenRoomIsGone() {
        // given -> 예약만 남고 방이 사라진 경우. 예약을 소비한 것으로 보고 끝낸다
        given(lockMatchRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.empty());

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verifyNoInteractions(updateMatchRoomPort, roomInfoAssembler, eventPublisher);
    }

    @Test
    @DisplayName("세션 엔진이면 확정한 방을 저장한 뒤 방 확정 아웃박스에 넘기고, 만들 때 건 러닝 예약 셋만 거둔다 — 세션이 건다(D-135)")
    void publishesRoomConfirmedOnSession() {
        // given -> 마감과 같은 트랜잭션이라 확정된 상태(MATCHED)의 방이 넘어가야 한다
        given(loadRunningEnginePort.load()).willReturn(RunningEngine.SESSION);
        RunningRoom room = room(RunningRoomStatus.MATCHING, 3);
        givenRoom(room);
        given(roomConfirmedPublisher.publish(room)).willReturn(true);

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then -> 리마인더(RUNNING_REMINDER)는 메인에 남는다
        InOrder inOrder = inOrder(updateMatchRoomPort, roomConfirmedPublisher, cancelScheduledJobsPort);
        inOrder.verify(updateMatchRoomPort).update(room);
        inOrder.verify(roomConfirmedPublisher).publish(room);
        inOrder.verify(cancelScheduledJobsPort).cancel(eq(Set.of(ScheduledJobType.RUNNING_READY,
                ScheduledJobType.RUNNING_START, ScheduledJobType.RUNNING_FORCE_FINISH)), eq(ROOM_ID),
                any(LocalDateTime.class));
        assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
    }

    @Test
    @DisplayName("세션 엔진이어도 방 확정을 쓰지 못했으면 러닝 예약을 남긴다 — 세션이 모르는 방은 메인 강제 종료가 정리한다")
    void keepsRunningJobsWhenNotPublished() {
        // given -> 실을 참가자를 하나도 못 읽었다
        given(loadRunningEnginePort.load()).willReturn(RunningEngine.SESSION);
        RunningRoom room = room(RunningRoomStatus.MATCHING, 3);
        givenRoom(room);
        given(roomConfirmedPublisher.publish(room)).willReturn(false);

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verifyNoInteractions(cancelScheduledJobsPort);
    }

    @Test
    @DisplayName("옛 엔진이면 만들 때 건 예약을 건드리지 않고 방 확정도 쓰지 않는다")
    void keepsRunningJobsOnLegacy() {
        // given
        RunningRoom room = room(RunningRoomStatus.MATCHING, 3);
        givenRoom(room);

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verify(updateMatchRoomPort).update(room);
        verifyNoInteractions(roomConfirmedPublisher, cancelScheduledJobsPort);
    }

    @Test
    @DisplayName("엔진 스위치는 마감할 때 한 번만 읽는다")
    void readsEngineOnce() {
        // given
        givenRoom(room(RunningRoomStatus.MATCHING, 3));

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verify(loadRunningEnginePort).load();
    }

    @Test
    @DisplayName("이미 확정된 방이 다시 깨도 방 확정 · 러닝 예약을 다시 건드리지 않고 스위치도 읽지 않는다")
    void skipsRoomConfirmedOnAlreadyClosedRoom() {
        // given -> 예약이 두 번 깨도 세션에는 한 번만 간다
        givenRoom(room(RunningRoomStatus.MATCHED, 3));

        // when
        closeMatchingHandler.handle(new CloseMatchingCommand(ROOM_ID));

        // then
        verifyNoInteractions(roomConfirmedPublisher, cancelScheduledJobsPort);
        verify(loadRunningEnginePort, never()).load();
    }

    private void givenRoom(RunningRoom room) {
        given(lockMatchRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room));
        // 확정되면 이벤트가 나간다 — 조립 결과는 이 테스트의 주제가 아니라 값만 채워둔다.
        // 확정하지 않고 빠지는 케이스도 있어 lenient다
        lenient().when(roomInfoAssembler.assemble(any(RunningRoom.class))).thenReturn(ROOM_INFO);
    }

    private RunningRoom updatedRoom() {
        ArgumentCaptor<RunningRoom> captor = ArgumentCaptor.forClass(RunningRoom.class);
        verify(updateMatchRoomPort).update(captor.capture());
        return captor.getValue();
    }

    // 마감 시각은 예약이 이미 판단했다 — 핸들러는 시각을 다시 보지 않으므로 start_at은 아무 값이어도 된다
    private static RunningRoom room(RunningRoomStatus status, int currentPlayerCount) {
        return room(RunningRoomType.MATCH, status, currentPlayerCount);
    }

    private static RunningRoom room(RunningRoomType type, RunningRoomStatus status, int currentPlayerCount) {
        List<SessionDraft> sessions = new ArrayList<>();
        for (int i = 0; i < currentPlayerCount; i++) {
            sessions.add(new SessionDraft(
                    new UserId(UuidCreator.getTimeOrderedEpoch()),
                    new RunningPlayerId(7L + i), 0, true));
        }
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(type)
                .status(status)
                .startAt(LocalDateTime.now().plusMinutes(10))
                .targetDistance(TARGET_DISTANCE)
                .avgPace(AVG_PACE)
                .currentPlayerCount(currentPlayerCount)
                .maxPlayerCount(4)
                .sessions(sessions)
                .closeAt(status == RunningRoomStatus.CANCELLED ? LocalDateTime.now() : null)
                .build();
    }
}
