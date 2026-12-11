package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishRunningRoomCommand;
import com.runiverse.running_session.application.running.command.forcefinish.RunningForceFinishExecutor;
import com.runiverse.running_session.application.running.command.forcefinish.RunningForceFinishListener;
import com.runiverse.running_session.application.running.command.forcefinish.RunningForceFinishRequestedEvent;
import com.runiverse.running_session.application.running.command.ready.NotifyRunningReadyCommand;
import com.runiverse.running_session.application.running.command.ready.RunningReadyExecutor;
import com.runiverse.running_session.application.running.command.roomstart.RunningStartExecutor;
import com.runiverse.running_session.application.running.command.roomstart.StartRunningRoomCommand;
import com.runiverse.running_session.application.running.port.in.ForceFinishRunningRoomUsecase;
import com.runiverse.running_session.application.running.port.in.NotifyRunningReadyUsecase;
import com.runiverse.running_session.application.running.port.in.StartRunningRoomUsecase;
import com.runiverse.running_session.domain.scheduling.vo.JobTarget;
import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("시작 · 곧 시작 · 강제 종료 예약 실행기 단위 테스트")
class RunningScheduleExecutorsTest {

    @Mock
    private StartRunningRoomUsecase startRunningRoomUsecase;
    @Mock
    private NotifyRunningReadyUsecase notifyRunningReadyUsecase;
    @Mock
    private ForceFinishRunningRoomUsecase forceFinishRunningRoomUsecase;

    @Test
    @DisplayName("시작 예약은 대상 방을 시작으로 넘기고 다시 걸지 않는다")
    void startExecutorStartsRoomOnce() {
        // given
        RunningStartExecutor executor = new RunningStartExecutor(startRunningRoomUsecase);

        // when & then
        assertThat(executor.type()).isEqualTo(ScheduledJobType.RUNNING_START);
        assertThat(executor.execute(JobTarget.of(ScheduledJobType.RUNNING_START, 125L))).isEmpty();
        verify(startRunningRoomUsecase).handle(new StartRunningRoomCommand(125L));
    }

    @Test
    @DisplayName("곧 시작 예약은 대상 방을 통지로 넘기고 다시 걸지 않는다")
    void readyExecutorNotifiesOnce() {
        // given
        RunningReadyExecutor executor = new RunningReadyExecutor(notifyRunningReadyUsecase);

        // when & then
        assertThat(executor.type()).isEqualTo(ScheduledJobType.RUNNING_READY);
        assertThat(executor.execute(JobTarget.of(ScheduledJobType.RUNNING_READY, 125L))).isEmpty();
        verify(notifyRunningReadyUsecase).handle(new NotifyRunningReadyCommand(125L));
    }

    @Test
    @DisplayName("강제 종료 예약은 뛰는 사람이 남았다는 답을 그대로 다시 걸 시각으로 돌려준다 (D-83)")
    void forceFinishExecutorReturnsRetryAt() {
        // given
        RunningForceFinishExecutor executor = new RunningForceFinishExecutor(forceFinishRunningRoomUsecase);
        LocalDateTime retryAt = LocalDateTime.of(2026, 12, 9, 1, 1);
        given(forceFinishRunningRoomUsecase.handle(new ForceFinishRunningRoomCommand(125L)))
                .willReturn(Optional.of(retryAt));

        // when & then
        assertThat(executor.type()).isEqualTo(ScheduledJobType.RUNNING_FORCE_FINISH);
        assertThat(executor.execute(JobTarget.of(ScheduledJobType.RUNNING_FORCE_FINISH, 125L))).contains(retryAt);
    }

    @Test
    @DisplayName("끝내기가 노쇼를 남기고 방을 닫았으면 리스너가 같은 강제 종료를 바로 돌린다")
    void forceFinishListenerRunsSameCleanup() {
        // given
        RunningForceFinishListener listener = new RunningForceFinishListener(forceFinishRunningRoomUsecase);

        // when
        listener.forceFinish(new RunningForceFinishRequestedEvent(125L));

        // then
        verify(forceFinishRunningRoomUsecase).handle(new ForceFinishRunningRoomCommand(125L));
    }
}
