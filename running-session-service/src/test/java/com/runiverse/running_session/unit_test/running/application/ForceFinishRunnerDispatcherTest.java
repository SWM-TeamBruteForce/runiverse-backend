package com.runiverse.running_session.unit_test.running.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_session.application.running.command.finish.FinishRunningCommand;
import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishRunnerDispatcher;
import com.runiverse.running_session.application.running.exception.RunningFinishInProgressException;
import com.runiverse.running_session.application.running.port.in.FinishRunningUsecase;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.support.LogCapture;
import ch.qos.logback.classic.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("강제 종료 러너 워커 단위 테스트")
class ForceFinishRunnerDispatcherTest {

    private static final long ROOM_ID = 125L;
    private static final UserId FIRST = new UserId(UuidCreator.getTimeOrderedEpoch());
    private static final UserId SECOND = new UserId(UuidCreator.getTimeOrderedEpoch());

    @Mock
    private FinishRunningUsecase finishRunningUsecase;

    private final List<Runnable> submitted = new ArrayList<>();

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("알람 트랜잭션이 커밋되기 전에는 워커에 넘기지 않는다")
    void waitsForCommit() {
        // given -> 다시 건 예약이 저장되기 전에 워커가 돌면, 도중에 죽었을 때 다음 알람이 없다
        TransactionSynchronizationManager.initSynchronization();
        ForceFinishRunnerDispatcher dispatcher = new ForceFinishRunnerDispatcher(submitted::add, finishRunningUsecase);

        // when
        dispatcher.dispatchAfterCommit(ROOM_ID, List.of(FIRST, SECOND));

        // then
        assertThat(submitted).isEmpty();

        // when -> 커밋
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        // then -> 러너마다 따로 넘긴다
        assertThat(submitted).hasSize(2);
        verifyNoInteractions(finishRunningUsecase);
        submitted.forEach(Runnable::run);
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, FIRST.value(), true));
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, SECOND.value(), true));
    }

    @Test
    @DisplayName("트랜잭션 밖이면 바로 넘긴다")
    void dispatchesImmediatelyWithoutTransaction() {
        // given -> 리스너 경로 등
        ForceFinishRunnerDispatcher dispatcher = new ForceFinishRunnerDispatcher(submitted::add, finishRunningUsecase);

        // when
        dispatcher.dispatchAfterCommit(ROOM_ID, List.of(FIRST));

        // then
        assertThat(submitted).hasSize(1);
    }

    @Test
    @DisplayName("마지막 시도도 커밋 뒤 러너마다 넘긴다")
    void dispatchesLastAttemptAfterCommit() {
        // given
        TransactionSynchronizationManager.initSynchronization();
        ForceFinishRunnerDispatcher dispatcher = new ForceFinishRunnerDispatcher(submitted::add, finishRunningUsecase);

        // when
        dispatcher.dispatchLastAttemptAfterCommit(ROOM_ID, List.of(FIRST));
        assertThat(submitted).isEmpty();
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        submitted.forEach(Runnable::run);

        // then
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, FIRST.value(), true));
    }

    @Test
    @DisplayName("마지막 시도가 실패하면 다시 하지 않는다는 것을 ERROR로 남긴다")
    void logsLastAttemptFailureAsError() {
        // given -> 다음 알람이 없다 — WARN '다음 알람에서 다시'로 남기면 아무도 손대지 않는다
        ForceFinishRunnerDispatcher dispatcher = new ForceFinishRunnerDispatcher(Runnable::run, finishRunningUsecase);
        willThrow(new IllegalStateException("DB down")).given(finishRunningUsecase).handle(any());
        LogCapture log = LogCapture.of(ForceFinishRunnerDispatcher.class);

        try {
            // when & then
            assertThatCode(() -> dispatcher.dispatchLastAttemptAfterCommit(ROOM_ID, List.of(FIRST)))
                    .doesNotThrowAnyException();
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[러닝] 강제 종료 러너 처리 실패: 다시 걸기 기간 초과로 다시 하지 않음 - roomId=" + ROOM_ID
                            + ", userId=" + FIRST.value());
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
            assertThat(log.messages(Level.WARN)).isEmpty();
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("마지막 시도에서 다른 종료가 처리 중이면 그 종료에 맡긴다는 것을 WARN으로 남긴다")
    void warnsWhenLastAttemptMeetsAnotherFinish() {
        // given -> 그 종료가 실패하면 러너가 남는다 — 평소(INFO)와 달리 다음 알람이 받쳐 주지 않는다
        ForceFinishRunnerDispatcher dispatcher = new ForceFinishRunnerDispatcher(Runnable::run, finishRunningUsecase);
        willThrow(new RunningFinishInProgressException()).given(finishRunningUsecase).handle(any());
        LogCapture log = LogCapture.of(ForceFinishRunnerDispatcher.class);

        try {
            // when
            dispatcher.dispatchLastAttemptAfterCommit(ROOM_ID, List.of(FIRST));

            // then
            assertThat(log.messages(Level.WARN)).containsExactly(
                    "[러닝] 강제 종료 러너 건너뜀: 다른 종료가 처리 중, 다시 걸기 기간 초과로 다시 하지 않음 - roomId="
                            + ROOM_ID + ", userId=" + FIRST.value());
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("평소 실패는 다음 알람에 맡기고 WARN으로 남긴다")
    void warnsOnOrdinaryFailure() {
        // given
        ForceFinishRunnerDispatcher dispatcher = new ForceFinishRunnerDispatcher(Runnable::run, finishRunningUsecase);
        willThrow(new IllegalStateException("S3 down")).given(finishRunningUsecase).handle(any());
        LogCapture log = LogCapture.of(ForceFinishRunnerDispatcher.class);

        try {
            // when
            dispatcher.dispatchAfterCommit(ROOM_ID, List.of(FIRST));

            // then
            assertThat(log.messages(Level.WARN)).containsExactly(
                    "[러닝] 강제 종료 러너 처리 실패: 다음 알람에서 다시 - roomId=" + ROOM_ID + ", userId=" + FIRST.value());
            assertThat(log.messages(Level.ERROR)).isEmpty();
        } finally {
            log.stop();
        }
    }
}
