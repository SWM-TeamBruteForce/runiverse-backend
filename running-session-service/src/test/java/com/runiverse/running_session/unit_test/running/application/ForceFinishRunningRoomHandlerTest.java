package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.finish.FinishRunningCommand;
import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishProperties;
import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishRunnerDispatcher;
import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishRunningRoomCommand;
import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishRunningRoomHandler;
import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishSteps;
import com.runiverse.running_session.application.running.common.RunningComboArchiver;
import com.runiverse.running_session.application.running.exception.RunningFinishInProgressException;
import com.runiverse.running_session.application.running.port.in.FinishRunningUsecase;
import com.runiverse.running_session.application.running.port.out.ClearPersistenceContextPort;
import com.runiverse.running_session.application.running.port.out.CloseRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.ExistsRunningRecordPort;
import com.runiverse.running_session.application.running.port.out.FinishRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishParticipantResultPort;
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
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 강제 종료 단위 테스트")
class ForceFinishRunningRoomHandlerTest {

    private static final long ROOM_ID = 125L;
    private static final int LEAVE_COOLDOWN_SECONDS = 1_200;
    private static final BigDecimal WEIGHT = new BigDecimal("68.5");
    private static final Duration RETRY_INTERVAL = Duration.ofMinutes(1);
    private static final ForceFinishProperties PROPERTIES =
            new ForceFinishProperties(RETRY_INTERVAL, Duration.ofHours(7));

    private static final UUID RUNNER = UUID.fromString("01a0f2d4-6180-7000-8000-446655440021");
    private static final UUID NO_SHOW = UUID.fromString("01a0f2d4-6180-7000-8000-446655440022");

    @Mock
    private LoadRunningRoomPort loadRunningRoomPort;

    @Mock
    private ClearPersistenceContextPort clearPersistenceContextPort;

    @Mock
    private LockRunningRoomPort lockRunningRoomPort;

    @Mock
    private FinishRunningPlayerPort finishRunningPlayerPort;

    @Mock
    private CloseRunningRoomPort closeRunningRoomPort;

    @Mock
    private ExistsRunningRecordPort existsRunningRecordPort;

    @Mock
    private PublishParticipantResultPort publishParticipantResultPort;

    @Mock
    private RunningComboArchiver runningComboArchiver;

    @Mock
    private FinishRunningUsecase finishRunningUsecase;

    private ForceFinishRunningRoomHandler handler;

    // 잠금 안 단계와 워커는 실물을 쓴다 — 무엇을 잠그고 언제 넘기는지가 이 테스트의 주제다.
    // 워커는 그 자리에서 돈다(스레드를 띄우면 단언 시점에 끝났는지 알 수 없다)
    @BeforeEach
    void setUp() {
        ForceFinishSteps steps = new ForceFinishSteps(clearPersistenceContextPort, lockRunningRoomPort,
                finishRunningPlayerPort, closeRunningRoomPort, existsRunningRecordPort,
                publishParticipantResultPort, runningComboArchiver);
        handler = new ForceFinishRunningRoomHandler(loadRunningRoomPort, steps,
                new ForceFinishRunnerDispatcher(Runnable::run, finishRunningUsecase), PROPERTIES);
    }

    @Test
    @DisplayName("뛰던 참가자는 일반 끝내기(forced=true)로 넘긴다")
    void delegatesRunnerToFinishRunning() {
        // given -> 트랙 분석 · 기록 생성 · 결과 발행을 여기서 다시 만들지 않는다
        givenRoom(() -> room(RunningRoomStatus.STARTED, 2,
                active(1L, RUNNER, RunningPlayerStatus.RUNNING), active(2L, NO_SHOW, RunningPlayerStatus.JOINED)));

        // when
        handler.handle(command());

        // then
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, RUNNER, true));
    }

    @Test
    @DisplayName("잠그고 다시 읽기 전에 영속성 컨텍스트를 비운다")
    void clearsPersistenceContextBeforeLocking() {
        // given -> 잠금 없이 읽은 방이 같은 트랜잭션에 남는다. 비우지 않으면 잠금 조회도 그 옛 객체를 돌려줘
        //          그사이 RUNNING_START로 뛰기 시작한 사람을 노쇼로 끝낸다
        givenRoom(() -> room(RunningRoomStatus.STARTED, 2,
                active(1L, RUNNER, RunningPlayerStatus.RUNNING), active(2L, NO_SHOW, RunningPlayerStatus.JOINED)));

        // when
        handler.handle(command());

        // then
        InOrder inOrder = inOrder(clearPersistenceContextPort, lockRunningRoomPort);
        inOrder.verify(clearPersistenceContextPort).flushAndClear();
        inOrder.verify(lockRunningRoomPort).lockById(new RunningRoomId(ROOM_ID));
    }

    @Test
    @DisplayName("한 번도 시작하지 않은 참가는 노쇼로 끝내고 결과를 보낸다")
    void finishesNoShowAndPublishesResult() {
        // given -> 2인 매칭 방이라 안 나타난 것이 곧 상대를 곤란하게 만든 것이다
        givenRoom(() -> room(RunningRoomStatus.STARTED, 2,
                active(1L, RUNNER, RunningPlayerStatus.RUNNING), active(2L, NO_SHOW, RunningPlayerStatus.JOINED)));

        // when
        handler.handle(command());

        // then -> 결과는 기록 없이 나간다. 뛰는 사람이 남아 방은 아직 닫지 않는다
        RoomPlayer finished = finishedPlayer();
        assertThat(finished.getUserId()).isEqualTo(new UserId(NO_SHOW));
        assertThat(finished.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
        assertThat(finished.getEndReason()).contains(RunningPlayerEndReason.NO_SHOW);
        ParticipantResult result = publishedResult();
        assertThat(result.player()).isSameAs(finished);
        assertThat(result.record()).isEmpty();
        assertThat(result.room().getStatus()).isEqualTo(RunningRoomStatus.STARTED);
        verifyNoInteractions(closeRunningRoomPort);
    }

    @Test
    @DisplayName("아무도 뛰지 않은 방은 취소로 닫고, 닫힌 상태를 노쇼 결과에 실어 완료로 답한다")
    void cancelsRoomNobodyRanIn() {
        // given -> 전원이 시작하지 않았다. 방을 닫아 줄 끝내기가 하나도 없다
        givenRoom(() -> room(RunningRoomStatus.STARTED, 2,
                active(1L, RUNNER, RunningPlayerStatus.JOINED), active(2L, NO_SHOW, RunningPlayerStatus.JOINED)));

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then -> 방을 먼저 닫아야 메인이 결과의 방 상태로 방을 닫는다(D-72)
        RunningRoom closed = closedRoom();
        assertThat(closed.getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
        assertThat(closed.getCloseAt()).isPresent();
        InOrder inOrder = inOrder(closeRunningRoomPort, publishParticipantResultPort);
        inOrder.verify(closeRunningRoomPort).close(any());
        inOrder.verify(publishParticipantResultPort, atLeastOnce()).publish(any());
        assertThat(publishedResult().room().getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
        // 남길 기록이 없어 콤보 상태만 지운다
        verify(runningComboArchiver).discardAfterCommit(ROOM_ID);
        verifyNoInteractions(finishRunningUsecase);
        assertThat(retryAt).isEmpty();
    }

    @Test
    @DisplayName("끝내기가 방을 닫지 못했으면 기록 유무로 닫는다")
    void closesRoomLeftOpenByRecordExistence() {
        // given -> 뛴 사람은 확정됐는데 방이 열린 채로 남았다. 남길 기록이 있으니 완료로 닫는다
        givenRoom(() -> room(RunningRoomStatus.STARTED, 1, ended(1L, RUNNER)));
        given(existsRunningRecordPort.existsInRoom(new RunningRoomId(ROOM_ID))).willReturn(true);

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then
        assertThat(closedRoom().getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
        verify(runningComboArchiver).archiveAfterCommit(ROOM_ID);
        verifyNoInteractions(finishRunningPlayerPort, publishParticipantResultPort);
        assertThat(retryAt).isEmpty();
    }

    @Test
    @DisplayName("이미 닫힌 방에 남은 노쇼도 끝내고, 방은 다시 닫지 않는다")
    void finishesNoShowLeftInClosedRoom() {
        // given -> 뛴 사람이 끝내 방은 FINISHED다. 시작하지 않은 사람은 다음 러닝을 영영 못 한다
        givenRoom(() -> closedRoom(ended(1L, RUNNER), active(2L, NO_SHOW, RunningPlayerStatus.JOINED)));

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then
        assertThat(finishedPlayer().getUserId()).isEqualTo(new UserId(NO_SHOW));
        assertThat(publishedResult().room().getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
        verifyNoInteractions(closeRunningRoomPort, existsRunningRecordPort, runningComboArchiver);
        assertThat(retryAt).isEmpty();
    }

    @Test
    @DisplayName("다 끝난 방은 잠그지 않고 완료로 답한다")
    void completesWithoutLockWhenAllDone() {
        // given -> 흔한 마지막 알람 — 마지막 러너의 끝내기가 방을 닫았다
        givenSnapshot(closedRoom(ended(1L, RUNNER)));

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then -> 다시 닫으면 그 전이를 덮어써 기록 있는 방이 취소로 남는다
        assertThat(retryAt).isEmpty();
        verifyNoInteractions(clearPersistenceContextPort, lockRunningRoomPort, closeRunningRoomPort,
                finishRunningPlayerPort, finishRunningUsecase);
    }

    @Test
    @DisplayName("방이 없으면 아무것도 하지 않고 완료로 답한다")
    void skipsWhenRoomIsGone() {
        // given -> 방 확정이 닿지 않은 채 예약만 남았다
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.empty());

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then
        assertThat(retryAt).isEmpty();
        verifyNoInteractions(lockRunningRoomPort, finishRunningPlayerPort, finishRunningUsecase);
    }

    @Test
    @DisplayName("뛰는 사람만 남았으면 잠그지 않고 워커로 넘긴 뒤 1분 뒤로 다시 걸어 달라고 답한다 (D-83)")
    void dispatchesRunnersWithoutLock() {
        // given -> 노쇼도 없고 방도 고칠 것이 없다
        givenSnapshot(room(RunningRoomStatus.STARTED, 1, active(1L, RUNNER, RunningPlayerStatus.RUNNING)));

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then -> 끝났는지는 다음 알람이 DB로 본다
        verifyNoInteractions(clearPersistenceContextPort, lockRunningRoomPort);
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, RUNNER, true));
        assertThat(retryAt).hasValueSatisfying(at -> assertThat(at)
                .isCloseTo(LocalDateTime.now().plus(RETRY_INTERVAL), within(5, ChronoUnit.SECONDS)));
    }

    @Test
    @DisplayName("다시 걸기 기간을 넘기면 러너를 한 번은 넘기고, 다시 걸지는 않는다")
    void triesOnceThenStopsAfterRetryWindow() {
        // given -> 강제 종료 + 7시간을 넘었다. 서버가 모두 오래 내려가 있다 켜져 이 알람이 처음일 수 있다
        givenSnapshot(room(RunningRoomStatus.STARTED, 1, LocalDateTime.now().minusHours(14),
                active(1L, RUNNER, RunningPlayerStatus.RUNNING)));

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, RUNNER, true));
        assertThat(retryAt).isEmpty();
    }

    @Test
    @DisplayName("러너 확정이 실패해도 던지지 않고 다음 알람에 맡긴다")
    void keepsRetryWhenRunnerFails() {
        // given -> S3 장애 등으로 이 러너를 끝내지 못했다
        givenSnapshot(room(RunningRoomStatus.STARTED, 1, active(1L, RUNNER, RunningPlayerStatus.RUNNING)));
        willThrow(new IllegalStateException("S3 down")).given(finishRunningUsecase).handle(any());

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then -> 던지면 워커 스레드에서 사라진다. 예약은 다시 걸려 있다
        assertThat(retryAt).isPresent();
    }

    @Test
    @DisplayName("본인 끝내기가 같은 러너를 끝내는 중이면 건너뛰고 다음 알람에 맡긴다")
    void skipsRunnerFinishingThemselves() {
        // given -> 강제 종료 정각에 러너가 직접 끝내기를 눌러 임대를 쥐고 있다
        givenSnapshot(room(RunningRoomStatus.STARTED, 1, active(1L, RUNNER, RunningPlayerStatus.RUNNING)));
        willThrow(new RunningFinishInProgressException()).given(finishRunningUsecase).handle(any());

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then
        assertThat(retryAt).isPresent();
    }

    @Test
    @DisplayName("잠금 없이 본 노쇼가 잠그기 전에 뛰기 시작했으면 끝내지 않고 러너로 넘긴다")
    void doesNotFinishPlayerWhoStartedBetween() {
        // given -> 잠금 없이는 JOINED, 잠그고 다시 읽으니 RUNNING_START가 먼저 들어와 RUNNING이다.
        //          실제 JPA에서 이 가정이 성립하는 것은 잠그기 전의 flushAndClear 덕분이다
        givenSnapshot(room(RunningRoomStatus.STARTED, 1, active(2L, NO_SHOW, RunningPlayerStatus.JOINED)));
        given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(
                room(RunningRoomStatus.STARTED, 1, active(2L, NO_SHOW, RunningPlayerStatus.RUNNING))));

        // when
        Optional<LocalDateTime> retryAt = handler.handle(command());

        // then -> 잠금 없이 읽은 값으로 고치지 않는다
        verify(finishRunningPlayerPort, never()).finish(any(), any());
        verifyNoInteractions(closeRunningRoomPort);
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, NO_SHOW, true));
        assertThat(retryAt).isPresent();
    }

    private static ForceFinishRunningRoomCommand command() {
        return new ForceFinishRunningRoomCommand(ROOM_ID);
    }

    // 잠금 없이 본 방과 잠그고 다시 읽은 방은 다른 인스턴스다 — 잠금 안 단계가 고친 것이 스냅숏에 새면 안 된다
    private void givenRoom(Supplier<RunningRoom> room) {
        givenSnapshot(room.get());
        lenient().when(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).thenReturn(Optional.of(room.get()));
    }

    private void givenSnapshot(RunningRoom room) {
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room));
    }

    private RoomPlayer finishedPlayer() {
        ArgumentCaptor<RoomPlayer> captor = ArgumentCaptor.forClass(RoomPlayer.class);
        verify(finishRunningPlayerPort).finish(any(), captor.capture());
        return captor.getValue();
    }

    private ParticipantResult publishedResult() {
        ArgumentCaptor<ParticipantResult> captor = ArgumentCaptor.forClass(ParticipantResult.class);
        verify(publishParticipantResultPort, atLeastOnce()).publish(captor.capture());
        return captor.getValue();
    }

    private RunningRoom closedRoom() {
        ArgumentCaptor<RunningRoom> captor = ArgumentCaptor.forClass(RunningRoom.class);
        verify(closeRunningRoomPort).close(captor.capture());
        return captor.getValue();
    }

    private static PlayerDraft active(long playerId, UUID userId, RunningPlayerStatus status) {
        return new PlayerDraft(playerId, userId, status, "완두콩", null, WEIGHT, null, null, null);
    }

    private static PlayerDraft ended(long playerId, UUID userId) {
        return new PlayerDraft(playerId, userId, RunningPlayerStatus.COMPLETED, null, null, null,
                RunningPlayerEndReason.COMPLETED, null, LocalDateTime.now().minusMinutes(5));
    }

    private static RunningRoom room(RunningRoomStatus status, int currentPlayerCount, PlayerDraft... players) {
        return room(status, currentPlayerCount, LocalDateTime.now().minusHours(6), players);
    }

    private static RunningRoom room(RunningRoomStatus status, int currentPlayerCount, LocalDateTime startAt,
                                    PlayerDraft... players) {
        return build(status, null, currentPlayerCount, startAt, players);
    }

    // 뛴 사람이 끝내 이미 닫힌 방
    private static RunningRoom closedRoom(PlayerDraft... players) {
        return build(RunningRoomStatus.FINISHED, LocalDateTime.now().minusMinutes(5), players.length,
                LocalDateTime.now().minusHours(6), players);
    }

    private static RunningRoom build(RunningRoomStatus status, LocalDateTime closeAt, int currentPlayerCount,
                                     LocalDateTime startAt, PlayerDraft... players) {
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.MATCH)
                .status(status)
                .startAt(startAt)
                .matchingClosedAt(startAt.minusMinutes(10))
                .forceFinishAt(startAt.plusHours(6))
                .closeAt(closeAt)
                .targetDistance(5_000)
                .currentPlayerCount(currentPlayerCount)
                .maxPlayerCount(4)
                .leaveCooldownSeconds(LEAVE_COOLDOWN_SECONDS)
                .earlyFinishCooldownSeconds(LEAVE_COOLDOWN_SECONDS)
                .players(List.of(players))
                .build();
    }
}
