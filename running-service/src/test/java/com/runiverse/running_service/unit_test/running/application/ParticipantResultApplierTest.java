package com.runiverse.running_service.unit_test.running.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.common.port.out.ExistsUserPort;
import com.runiverse.running_service.application.match.common.MatchRoomChangedEvent;
import com.runiverse.running_service.application.match.common.RoomChatPresenceWriter;
import com.runiverse.running_service.application.match.common.RoomInfoAssembler;
import com.runiverse.running_service.application.match.port.out.LockMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.LockMatchRoomPort;
import com.runiverse.running_service.application.match.port.out.MatchCooldownPort;
import com.runiverse.running_service.application.match.port.out.MatchStreamEvent;
import com.runiverse.running_service.application.match.port.out.RoomInfo;
import com.runiverse.running_service.application.match.port.out.UpdateMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.UpdateMatchRoomPort;
import com.runiverse.running_service.application.running.common.ParticipantEndReason;
import com.runiverse.running_service.application.running.common.ParticipantResult;
import com.runiverse.running_service.application.running.common.ParticipantResultApplier;
import com.runiverse.running_service.application.running.common.ResultRoomStatus;
import com.runiverse.running_service.application.running.common.RunningAvgPaceRecalculator;
import com.runiverse.running_service.application.running.exception.RunningResultNotApplicableException;
import com.runiverse.running_service.application.running.port.out.RunningRecordOwner;
import com.runiverse.running_service.application.running.port.out.RunningRecordReplica;
import com.runiverse.running_service.application.running.port.out.SaveRunningRecordReplicaPort;
import com.runiverse.running_service.application.user.port.out.ExistsOnboardingPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.RunningPlayer;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.record.exception.SplitNumberNotSequentialException;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.RunningRoom.SessionDraft;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

// 결과 하나를 사본에 적는 순서(architecture 「메인 사본과 반영」 2–9)와 거르기 · 보관 판정을 본다.
// 실제 SQL(충돌 무시 · 조건부 UPDATE · 잠금)은 E2E가 본다(D-110 6)
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("참가자 결과 반영 서비스 단위 테스트")
class ParticipantResultApplierTest {

    private static final long ROOM_ID = 125L;
    private static final long PLAYER_ID = 301L;
    private static final long RECORD_ID = 1_000_001L;
    private static final long SEGMENT_1 = 1_000_003L;
    private static final long SEGMENT_2 = 1_000_004L;
    // Google 예제 — 점 3개 · 점 2개
    private static final String THREE_POINTS = "_p~iF~ps|U_ulLnnqC_mqNvxq`@";
    private static final String TWO_POINTS = "_p~iF~ps|U_ulLnnqC";
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 1, 21, 0, 3);
    private static final LocalDateTime END = LocalDateTime.of(2026, 12, 1, 21, 41, 55);
    private static final LocalDateTime FINALIZED = LocalDateTime.of(2026, 12, 1, 21, 42, 10);

    @Mock
    private LockMatchApplicationPort lockMatchApplicationPort;
    @Mock
    private LockMatchRoomPort lockMatchRoomPort;
    @Mock
    private SaveRunningRecordReplicaPort saveRunningRecordReplicaPort;
    @Mock
    private UpdateMatchApplicationPort updateMatchApplicationPort;
    @Mock
    private UpdateMatchRoomPort updateMatchRoomPort;
    @Mock
    private MatchCooldownPort matchCooldownPort;
    @Mock
    private RunningAvgPaceRecalculator runningAvgPaceRecalculator;
    @Mock
    private ExistsUserPort existsUserPort;
    @Mock
    private ExistsOnboardingPort existsOnboardingPort;
    @Mock
    private RoomChatPresenceWriter roomChatPresenceWriter;
    @Mock
    private RoomInfoAssembler roomInfoAssembler;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private ParticipantResultApplier applier;

    private UUID userId;
    private RunningRoomId roomId;

    @BeforeEach
    void setUp() {
        userId = UuidCreator.getTimeOrderedEpoch();
        roomId = new RunningRoomId(ROOM_ID);
        given(lockMatchApplicationPort.lockInRoom(roomId, new UserId(userId)))
                .willReturn(Optional.of(player(RunningPlayerStatus.JOINED)));
        given(lockMatchRoomPort.lockById(roomId))
                .willReturn(Optional.of(room(RunningRoomStatus.MATCHED, START.minusSeconds(3))));
        given(saveRunningRecordReplicaPort.insertRecordIfAbsent(any())).willReturn(true);
        given(saveRunningRecordReplicaPort.loadSegmentRecordIds(anyList()))
                .willReturn(Map.of(SEGMENT_1, RECORD_ID, SEGMENT_2, RECORD_ID));
        given(existsUserPort.existsById(new UserId(userId))).willReturn(true);
        given(existsOnboardingPort.existsByUserId(new UserId(userId))).willReturn(true);
    }

    @Nested
    @DisplayName("처음 받은 완주 결과")
    class FirstResult {

        @Test
        @DisplayName("참가 → 방을 잠그고 기록 · 조각 · 구간을 넣은 뒤 상태 · 평균 페이스 · 자리 · 방 순서로 적는다")
        void appliesInOrder() {
            // when
            applier.apply(completed(record(), ResultRoomStatus.FINISHED));

            // then
            InOrder order = inOrder(lockMatchApplicationPort, lockMatchRoomPort, saveRunningRecordReplicaPort,
                    updateMatchApplicationPort, runningAvgPaceRecalculator, updateMatchRoomPort);
            order.verify(lockMatchApplicationPort).lockInRoom(roomId, new UserId(userId));
            order.verify(lockMatchRoomPort).lockById(roomId);
            order.verify(saveRunningRecordReplicaPort).insertRecordIfAbsent(any());
            order.verify(saveRunningRecordReplicaPort).insertSegmentsIfAbsent(any());
            order.verify(saveRunningRecordReplicaPort).loadSegmentRecordIds(List.of(SEGMENT_1, SEGMENT_2));
            order.verify(saveRunningRecordReplicaPort).insertSplits(any());
            order.verify(updateMatchApplicationPort).writeResultStatus(
                    eq(new RunningPlayerId(PLAYER_ID)), eq(RunningPlayerStatus.COMPLETED), any());
            order.verify(runningAvgPaceRecalculator).recalculate(new UserId(userId));
            order.verify(updateMatchApplicationPort).releaseSeat(
                    eq(roomId), eq(new UserId(userId)), eq(new RunningPlayerId(PLAYER_ID)), any());
            order.verify(updateMatchRoomPort).closeIfOpen(eq(roomId), eq(RunningRoomStatus.FINISHED),
                    eq(FINALIZED), any());
            verify(matchCooldownPort, never()).extendUntil(any(), any());
            verify(updateMatchRoomPort, never()).markInvitationLeft(any(), any(), any());
        }

        @Test
        @DisplayName("쿨다운은 자리를 풀기 전에 받은 절대 시각으로 건다(I6)")
        void startsCooldownBeforeReleasingSeat() {
            // given
            LocalDateTime until = FINALIZED.plusMinutes(20);
            ParticipantResult result = result(ParticipantEndReason.EARLY_FINISH,
                    RunningPlayerStatus.RUNNING_LEFT_PENALTY, until, record(), ResultRoomStatus.IN_PROGRESS);

            // when
            applier.apply(result);

            // then
            InOrder order = inOrder(matchCooldownPort, updateMatchApplicationPort);
            order.verify(matchCooldownPort).extendUntil(new UserId(userId), until);
            order.verify(updateMatchApplicationPort).releaseSeat(any(), any(), any(), any());
        }

        @Test
        @DisplayName("방이 진행 중이면 방 행을 건드리지 않는다")
        void leavesInProgressRoomAlone() {
            // when
            applier.apply(completed(record(), ResultRoomStatus.IN_PROGRESS));

            // then
            verify(updateMatchRoomPort, never()).closeIfOpen(any(), any(), any(), any());
        }

        @Test
        @DisplayName("방이 이미 다른 끝 상태면 바꾸지 않는다 — 끝 상태는 되돌리지 않는다")
        void keepsOtherTerminalRoomStatus() {
            // given
            given(lockMatchRoomPort.lockById(roomId))
                    .willReturn(Optional.of(room(RunningRoomStatus.CANCELLED, START.minusSeconds(3))));

            // when
            applier.apply(completed(record(), ResultRoomStatus.FINISHED));

            // then
            verify(updateMatchRoomPort, never()).closeIfOpen(any(), any(), any(), any());
        }

        @Test
        @DisplayName("온보딩 행이 없으면 평균 페이스만 건너뛰고 나머지는 적는다")
        void skipsAvgPaceWithoutOnboarding() {
            // given
            given(existsOnboardingPort.existsByUserId(new UserId(userId))).willReturn(false);

            // when
            applier.apply(completed(record(), ResultRoomStatus.FINISHED));

            // then
            verify(runningAvgPaceRecalculator, never()).recalculate(any());
            verify(updateMatchApplicationPort).releaseSeat(any(), any(), any(), any());
            verify(updateMatchRoomPort).closeIfOpen(any(), any(), any(), any());
        }

        @Test
        @DisplayName("기록이 없으면 사본 · 평균 페이스 없이 상태와 자리만 적는다")
        void appliesWithoutRecord() {
            // when
            applier.apply(result(ParticipantEndReason.NO_SHOW, RunningPlayerStatus.MATCHED_LEFT_PENALTY, null,
                    null, ResultRoomStatus.IN_PROGRESS));

            // then
            verifyNoInteractions(saveRunningRecordReplicaPort, runningAvgPaceRecalculator);
            verify(updateMatchApplicationPort).writeResultStatus(any(), eq(RunningPlayerStatus.MATCHED_LEFT_PENALTY),
                    any());
            verify(updateMatchApplicationPort).releaseSeat(any(), any(), any(), any());
        }
    }

    @Nested
    @DisplayName("다시 받은 결과")
    class Redelivered {

        @Test
        @DisplayName("참가자가 이미 끝 상태면 기록 사본만 넣고 상태 · 자리 · 방은 적지 않는다")
        void stopsAfterRecordWhenTerminal() {
            // given
            given(lockMatchApplicationPort.lockInRoom(roomId, new UserId(userId)))
                    .willReturn(Optional.of(player(RunningPlayerStatus.COMPLETED)));

            // when
            applier.apply(completed(record(), ResultRoomStatus.FINISHED));

            // then
            verify(saveRunningRecordReplicaPort).insertRecordIfAbsent(any());
            verifyNoInteractions(updateMatchApplicationPort, updateMatchRoomPort, matchCooldownPort,
                    runningAvgPaceRecalculator, roomChatPresenceWriter);
        }

        @Test
        @DisplayName("같은 번호의 기록이 같은 참가자 것이면 구간은 넣지 않고 이어서 적는다")
        void skipsSplitsWhenRecordExists() {
            // given
            given(saveRunningRecordReplicaPort.insertRecordIfAbsent(any())).willReturn(false);
            given(saveRunningRecordReplicaPort.loadRecordOwner(RECORD_ID))
                    .willReturn(Optional.of(new RunningRecordOwner(roomId, new UserId(userId))));

            // when
            applier.apply(completed(record(), ResultRoomStatus.FINISHED));

            // then
            verify(saveRunningRecordReplicaPort, never()).insertSplits(any());
            verify(runningAvgPaceRecalculator).recalculate(new UserId(userId));
            verify(updateMatchApplicationPort).releaseSeat(any(), any(), any(), any());
        }
    }

    @Nested
    @DisplayName("쓸 수 없는 결과는 보관으로 보낸다")
    class NotApplicable {

        @Test
        @DisplayName("참가 행이 없다")
        void rejectsMissingParticipant() {
            // given
            given(lockMatchApplicationPort.lockInRoom(roomId, new UserId(userId))).willReturn(Optional.empty());

            // when & then
            assertThatThrownBy(() -> applier.apply(completed(record(), ResultRoomStatus.FINISHED)))
                    .isInstanceOf(RunningResultNotApplicableException.class)
                    .hasMessageContaining("참가 행이 없다");
            verifyNoInteractions(saveRunningRecordReplicaPort, updateMatchApplicationPort);
        }

        @Test
        @DisplayName("받은 참가 번호가 잠근 행 번호와 다르다")
        void rejectsDifferentPlayerId() {
            // given
            given(lockMatchApplicationPort.lockInRoom(roomId, new UserId(userId)))
                    .willReturn(Optional.of(player(RunningPlayerStatus.JOINED, PLAYER_ID + 1)));

            // when & then
            assertThatThrownBy(() -> applier.apply(completed(record(), ResultRoomStatus.FINISHED)))
                    .isInstanceOf(RunningResultNotApplicableException.class)
                    .hasMessageContaining("참가 번호가 다르다");
            verifyNoInteractions(saveRunningRecordReplicaPort, updateMatchApplicationPort);
        }

        @Test
        @DisplayName("방이 없다")
        void rejectsMissingRoom() {
            // given
            given(lockMatchRoomPort.lockById(roomId)).willReturn(Optional.empty());

            // when & then
            assertThatThrownBy(() -> applier.apply(completed(record(), ResultRoomStatus.FINISHED)))
                    .isInstanceOf(RunningResultNotApplicableException.class)
                    .hasMessageContaining("방이 없다");
        }

        @Test
        @DisplayName("같은 기록 번호가 다른 참가자 것이다")
        void rejectsRecordOfAnotherParticipant() {
            // given
            given(saveRunningRecordReplicaPort.insertRecordIfAbsent(any())).willReturn(false);
            given(saveRunningRecordReplicaPort.loadRecordOwner(RECORD_ID)).willReturn(Optional.of(
                    new RunningRecordOwner(new RunningRoomId(ROOM_ID + 1), new UserId(userId))));

            // when & then
            assertThatThrownBy(() -> applier.apply(completed(record(), ResultRoomStatus.FINISHED)))
                    .isInstanceOf(RunningResultNotApplicableException.class)
                    .hasMessageContaining("기록 번호의 주인이 다르다");
            verify(saveRunningRecordReplicaPort, never()).insertSegmentsIfAbsent(any());
            verifyNoInteractions(updateMatchApplicationPort);
        }

        @Test
        @DisplayName("기록을 넣지 못했는데 주인 조회가 비면 '이미 반영'이 아니라 보관이다")
        void rejectsMissingOwner() {
            // given
            given(saveRunningRecordReplicaPort.insertRecordIfAbsent(any())).willReturn(false);
            given(saveRunningRecordReplicaPort.loadRecordOwner(RECORD_ID)).willReturn(Optional.empty());

            // when & then
            assertThatThrownBy(() -> applier.apply(completed(record(), ResultRoomStatus.FINISHED)))
                    .isInstanceOf(RunningResultNotApplicableException.class)
                    .hasMessageContaining("주인을 찾지 못했다");
        }

        @Test
        @DisplayName("조각 하나라도 다른 기록의 것이다 — 기록을 새로 넣었어도 본다")
        void rejectsSegmentOfAnotherRecord() {
            // given
            given(saveRunningRecordReplicaPort.loadSegmentRecordIds(anyList()))
                    .willReturn(Map.of(SEGMENT_1, RECORD_ID, SEGMENT_2, RECORD_ID + 7));

            // when & then
            assertThatThrownBy(() -> applier.apply(completed(record(), ResultRoomStatus.FINISHED)))
                    .isInstanceOf(RunningResultNotApplicableException.class)
                    .hasMessageContaining("runningSegmentId=" + SEGMENT_2);
            verify(saveRunningRecordReplicaPort, never()).insertSplits(any());
        }

        @Test
        @DisplayName("기록이 있는데 최종 상태가 달리기를 시작하지 않은 상태다 — 잠그기 전에 거른다")
        void rejectsRecordWithoutStartedStatus() {
            // when & then
            assertThatThrownBy(() -> applier.apply(result(ParticipantEndReason.LEFT_AFTER_CONFIRM,
                    RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, record(), ResultRoomStatus.IN_PROGRESS)))
                    .isInstanceOf(RunningResultNotApplicableException.class);
            verifyNoInteractions(lockMatchApplicationPort, saveRunningRecordReplicaPort);
        }

        @Test
        @DisplayName("구간 인덱스가 조각 경로 점 수 밖이다")
        void rejectsRouteIndexOutOfPolyline() {
            // given — 둘째 조각은 점이 2개라 [0, 2]는 밖이다
            RunningRecordReplica record = record(List.of(
                    split(SEGMENT_1, 1, 0, 1, START, START.plusSeconds(4)),
                    split(SEGMENT_1, 2, 1, 2, START.plusSeconds(4), START.plusSeconds(8)),
                    split(SEGMENT_2, 3, 0, 0, START.plusMinutes(20), START.plusMinutes(20).plusSeconds(4)),
                    split(SEGMENT_2, 4, 0, 2, START.plusMinutes(20).plusSeconds(4),
                            START.plusMinutes(20).plusSeconds(8))));

            // when & then
            assertThatThrownBy(() -> applier.apply(completed(record, ResultRoomStatus.FINISHED)))
                    .isInstanceOf(RunningResultNotApplicableException.class)
                    .hasMessageContaining("pointCount=2");
            verifyNoInteractions(lockMatchApplicationPort);
        }

        @Test
        @DisplayName("구간의 조각이 결과에 없다")
        void rejectsSplitOfUnknownSegment() {
            // given
            RunningRecordReplica record = record(List.of(
                    split(SEGMENT_1, 1, 0, 1, START, START.plusSeconds(4)),
                    split(SEGMENT_2 + 1, 2, 0, 0, START.plusMinutes(20), START.plusMinutes(20).plusSeconds(4))));

            // when & then
            assertThatThrownBy(() -> applier.apply(completed(record, ResultRoomStatus.FINISHED)))
                    .isInstanceOf(RunningResultNotApplicableException.class)
                    .hasMessageContaining("구간의 조각이 결과에 없다");
        }

        @Test
        @DisplayName("기록 내용이 도메인 규칙에 어긋난다 — 구간 번호가 이어지지 않는다")
        void rejectsRecordBreakingDomainRules() {
            // given
            RunningRecordReplica record = record(List.of(
                    split(SEGMENT_1, 1, 0, 1, START, START.plusSeconds(4)),
                    split(SEGMENT_1, 3, 1, 2, START.plusSeconds(4), START.plusSeconds(8))));

            // when & then
            assertThatThrownBy(() -> applier.apply(completed(record, ResultRoomStatus.FINISHED)))
                    .isInstanceOf(SplitNumberNotSequentialException.class);
            verifyNoInteractions(lockMatchApplicationPort);
        }
    }

    @Nested
    @DisplayName("떠난 끝 · 탈퇴한 사용자")
    class LeaveAndDeletedUser {

        @Test
        @DisplayName("시작 전 확정 뒤 이탈이면 초대를 LEFT로 바꾸고 대기방 채팅에 '나갔다' 줄을 남긴다")
        void writesLeftLineBeforeStart() {
            // given
            RunningRoom room = room(RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(5));
            given(lockMatchRoomPort.lockById(roomId)).willReturn(Optional.of(room));
            given(roomInfoAssembler.assemble(room)).willReturn(roomInfo(room));

            // when
            applier.apply(leftAfterConfirm());

            // then
            verify(updateMatchRoomPort).markInvitationLeft(eq(roomId), eq(new UserId(userId)), any());
            verify(roomChatPresenceWriter).left(room, new UserId(userId));
        }

        @Test
        @DisplayName("시작 전 확정 뒤 이탈이면 자리를 푼 뒤 조립한 방 정보를 남은 참가자에게 알린다")
        void notifiesRemainingPlayersBeforeStart() {
            // given
            RunningRoom room = room(RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(5));
            given(lockMatchRoomPort.lockById(roomId)).willReturn(Optional.of(room));
            RoomInfo roomInfo = roomInfo(room);
            given(roomInfoAssembler.assemble(room)).willReturn(roomInfo);

            // when
            applier.apply(leftAfterConfirm());

            // then
            InOrder order = inOrder(updateMatchApplicationPort, roomInfoAssembler, eventPublisher);
            order.verify(updateMatchApplicationPort).releaseSeat(any(), any(), any(), any());
            order.verify(roomInfoAssembler).assemble(room);
            order.verify(eventPublisher).publishEvent(
                    new MatchRoomChangedEvent(MatchStreamEvent.updated(roomInfo)));
        }

        @Test
        @DisplayName("마지막 사람이 나가 방이 닫히면 방 정보를 알리지 않는다")
        void doesNotNotifyClosedRoom() {
            // given
            given(lockMatchRoomPort.lockById(roomId))
                    .willReturn(Optional.of(room(RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(5))));

            // when
            applier.apply(result(ParticipantEndReason.LEFT_AFTER_CONFIRM,
                    RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null, ResultRoomStatus.CANCELLED));

            // then
            verifyNoInteractions(roomInfoAssembler, eventPublisher);
        }

        @Test
        @DisplayName("시작 시각이 지났으면 초대만 바꾸고 채팅 줄은 남기지 않는다 — 채팅이 닫혔다")
        void skipsLeftLineAfterStart() {
            // given
            given(lockMatchRoomPort.lockById(roomId))
                    .willReturn(Optional.of(room(RunningRoomStatus.MATCHED, LocalDateTime.now().minusMinutes(1))));

            // when
            applier.apply(leftAfterConfirm());

            // then
            verify(updateMatchRoomPort).markInvitationLeft(any(), any(), any());
            verifyNoInteractions(roomChatPresenceWriter, roomInfoAssembler, eventPublisher);
        }

        @Test
        @DisplayName("완주는 초대 · 채팅을 건드리지 않는다")
        void completedDoesNotLeave() {
            // when
            applier.apply(completed(record(), ResultRoomStatus.FINISHED));

            // then
            verify(updateMatchRoomPort, never()).markInvitationLeft(any(), any(), any());
            verifyNoInteractions(roomChatPresenceWriter, roomInfoAssembler, eventPublisher);
        }

        @Test
        @DisplayName("탈퇴한 사용자면 평균 페이스 · 쿨다운 · 초대 · 채팅만 건너뛰고 사본 · 상태 · 자리 · 방은 적는다")
        void skipsUserStepsForDeletedUser() {
            // given
            given(existsUserPort.existsById(new UserId(userId))).willReturn(false);
            given(lockMatchRoomPort.lockById(roomId))
                    .willReturn(Optional.of(room(RunningRoomStatus.MATCHED, LocalDateTime.now().plusMinutes(5))));
            ParticipantResult result = result(ParticipantEndReason.LEFT_AFTER_CONFIRM,
                    RunningPlayerStatus.RUNNING_LEFT_PENALTY, FINALIZED.plusMinutes(20), record(),
                    ResultRoomStatus.CANCELLED);

            // when
            applier.apply(result);

            // then
            verify(saveRunningRecordReplicaPort).insertSplits(any());
            verify(updateMatchApplicationPort).writeResultStatus(any(), any(), any());
            verify(updateMatchApplicationPort).releaseSeat(any(), any(), any(), any());
            verify(updateMatchRoomPort).closeIfOpen(eq(roomId), eq(RunningRoomStatus.CANCELLED), any(), any());
            verifyNoInteractions(runningAvgPaceRecalculator, matchCooldownPort, roomChatPresenceWriter,
                    roomInfoAssembler, eventPublisher);
            verify(updateMatchRoomPort, never()).markInvitationLeft(any(), any(), any());
        }
    }

    private ParticipantResult completed(RunningRecordReplica record, ResultRoomStatus roomStatus) {
        return result(ParticipantEndReason.COMPLETED, RunningPlayerStatus.COMPLETED, null, record, roomStatus);
    }

    private ParticipantResult leftAfterConfirm() {
        return result(ParticipantEndReason.LEFT_AFTER_CONFIRM, RunningPlayerStatus.MATCHED_LEFT_PENALTY,
                null, null, ResultRoomStatus.IN_PROGRESS);
    }

    private ParticipantResult result(ParticipantEndReason endReason, RunningPlayerStatus finalStatus,
                                     LocalDateTime cooldownUntil, RunningRecordReplica record,
                                     ResultRoomStatus roomStatus) {
        return new ParticipantResult(roomId, new UserId(userId), PLAYER_ID, endReason, finalStatus, cooldownUntil,
                record, roomStatus, roomStatus == ResultRoomStatus.IN_PROGRESS ? null : FINALIZED);
    }

    // 조각 둘 · 구간 셋 — 둘째 조각의 첫 구간은 0번 점 하나만 가리킨다(끊긴 곳에 걸친 구간)
    private RunningRecordReplica record() {
        return record(List.of(
                split(SEGMENT_1, 1, 0, 1, START, START.plusSeconds(4)),
                split(SEGMENT_1, 2, 1, 2, START.plusSeconds(4), START.plusSeconds(8)),
                split(SEGMENT_2, 3, 0, 0, START.plusMinutes(20), START.plusMinutes(20).plusSeconds(4))));
    }

    private RunningRecordReplica record(List<RunningRecordReplica.Split> splits) {
        return new RunningRecordReplica(RECORD_ID, roomId, new UserId(userId), FINALIZED, START, END, 5000, 2512,
                502, 168, 22, 310, 61, new BigDecimal("15.0"), "gps-tracks/" + userId + "/125/2026-12-01.json",
                List.of(new RunningRecordReplica.Segment(SEGMENT_1, 1, THREE_POINTS),
                        new RunningRecordReplica.Segment(SEGMENT_2, 2, TWO_POINTS)),
                splits);
    }

    private static RunningRecordReplica.Split split(long segmentId, int splitNumber, int startIndex, int endIndex,
                                                    LocalDateTime startAt, LocalDateTime endAt) {
        return new RunningRecordReplica.Split(segmentId, splitNumber, 10, 4, 400, 168, null, 1,
                startIndex, endIndex, startAt, endAt);
    }

    private RunningPlayer player(RunningPlayerStatus status) {
        return player(status, PLAYER_ID);
    }

    private RunningPlayer player(RunningPlayerStatus status, long playerId) {
        return RunningPlayer.builder()
                .runningPlayerId(playerId)
                .userId(userId)
                .status(status)
                .avgPace(502)
                .targetDistance(5000)
                .startAt(START)
                .build();
    }

    private static RoomInfo roomInfo(RunningRoom room) {
        return new RoomInfo(ROOM_ID, room.getType(), room.getStatus(), room.getStartAt(), room.getStartAt(),
                5000, 502, List.of(), List.of());
    }

    private RunningRoom room(RunningRoomStatus status, LocalDateTime startAt) {
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.INVITE)
                .status(status)
                .startAt(startAt)
                .closeAt(status.isTerminal() ? FINALIZED : null)
                .targetDistance(5000)
                .avgPace(502)
                .currentPlayerCount(2)
                .maxPlayerCount(4)
                .sessions(List.of(
                        new SessionDraft(new UserId(userId), new RunningPlayerId(PLAYER_ID), 0, true),
                        new SessionDraft(new UserId(UuidCreator.getTimeOrderedEpoch()),
                                new RunningPlayerId(PLAYER_ID + 1), 0, true)))
                .build();
    }
}
