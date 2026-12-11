package com.runiverse.running_session.unit_test.scheduling.application;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.scheduling.RunningScheduleSweepProperties;
import com.runiverse.running_session.application.scheduling.command.run.RunScheduledJobCommand;
import com.runiverse.running_session.application.scheduling.command.sweep.SweepOverdueJobsHandler;
import com.runiverse.running_session.application.scheduling.port.in.RunScheduledJobUsecase;
import com.runiverse.running_session.application.scheduling.port.out.LoadOverdueJobsPort;
import com.runiverse.running_session.domain.scheduling.ScheduledJob;
import com.runiverse.running_session.domain.scheduling.vo.JobTarget;
import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;
import com.runiverse.running_session.support.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("밀린 예약 훑기 단위 테스트")
class SweepOverdueJobsHandlerTest {

    private static final Duration GRACE = Duration.ofSeconds(30);
    private static final int BATCH = 100;

    @Mock
    private LoadOverdueJobsPort loadOverdueJobsPort;
    @Mock
    private RunScheduledJobUsecase runScheduledJobUsecase;

    private SweepOverdueJobsHandler handler;
    private LogCapture log;

    @BeforeEach
    void setUp() {
        handler = new SweepOverdueJobsHandler(loadOverdueJobsPort, runScheduledJobUsecase,
                new RunningScheduleSweepProperties(Duration.ofSeconds(30), GRACE, BATCH));
        log = LogCapture.of(SweepOverdueJobsHandler.class);
    }

    @AfterEach
    void tearDown() {
        log.stop();
    }

    @Test
    @DisplayName("지금 - 유예보다 앞선 예약을 정한 수만큼 읽는다 — 제때 깬 타이머와 겹치지 않게")
    void loadsJobsPastGrace() {
        // given
        given(loadOverdueJobsPort.loadOverdue(any(), eq(BATCH))).willReturn(List.of());
        LocalDateTime before = LocalDateTime.now();

        // when
        handler.sweep();

        // then
        ArgumentCaptor<LocalDateTime> dueBefore = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(loadOverdueJobsPort).loadOverdue(dueBefore.capture(), eq(BATCH));
        assertThat(dueBefore.getValue())
                .isAfterOrEqualTo(before.minus(GRACE))
                .isBeforeOrEqualTo(LocalDateTime.now().minus(GRACE));
    }

    @Test
    @DisplayName("밀린 것이 없으면 아무것도 돌리지 않고 로그도 남기지 않는다")
    void doesNothingWhenNoneOverdue() {
        // given
        given(loadOverdueJobsPort.loadOverdue(any(), eq(BATCH))).willReturn(List.of());

        // when
        handler.sweep();

        // then
        verifyNoInteractions(runScheduledJobUsecase);
        assertThat(log.messages(Level.WARN)).isEmpty();
    }

    @Test
    @DisplayName("밀린 예약을 하나씩 실행으로 넘기고 몇 건인지 WARN으로 남긴다")
    void runsEachOverdueJob() {
        // given
        given(loadOverdueJobsPort.loadOverdue(any(), eq(BATCH))).willReturn(List.of(job(1L), job(2L)));

        // when
        handler.sweep();

        // then -> 잠금 · is_sent 확인은 실행 쪽이 한다 — 다른 인스턴스가 먼저 돌렸으면 거기서 빠진다
        verify(runScheduledJobUsecase).handle(new RunScheduledJobCommand(1L));
        verify(runScheduledJobUsecase).handle(new RunScheduledJobCommand(2L));
        assertThat(log.messages(Level.WARN)).containsExactly("[예약] 밀린 예약 다시 실행 - overdueCount=2");
    }

    @Test
    @DisplayName("한 건이 터져도 나머지를 돌리고 터진 건은 ERROR로 남긴다")
    void continuesAfterFailure() {
        // given
        given(loadOverdueJobsPort.loadOverdue(any(), eq(BATCH))).willReturn(List.of(job(1L), job(2L)));
        willThrow(new IllegalStateException("boom"))
                .given(runScheduledJobUsecase).handle(new RunScheduledJobCommand(1L));

        // when
        handler.sweep();

        // then
        verify(runScheduledJobUsecase).handle(new RunScheduledJobCommand(2L));
        assertThat(log.messages(Level.ERROR))
                .containsExactly("[예약] 밀린 예약 실행 실패: 처리하지 못한 예외 - scheduledJobId=1");
    }

    private static ScheduledJob job(long id) {
        return ScheduledJob.builder()
                .scheduledJobId(id)
                .target(JobTarget.of(ScheduledJobType.RUNNING_START, 125L))
                .executeAt(LocalDateTime.of(2026, 12, 9, 19, 0))
                .build();
    }
}
