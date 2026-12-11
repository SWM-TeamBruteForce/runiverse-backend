package com.runiverse.running_service.unit_test.scheduling.application;

import ch.qos.logback.classic.Level;
import com.runiverse.running_service.application.match.common.InviteProperties;
import com.runiverse.running_service.application.match.common.MatchProperties;
import com.runiverse.running_service.application.scheduling.command.recover.RedriveOverdueJobsHandler;
import com.runiverse.running_service.application.scheduling.command.recover.SchedulingRedriveProperties;
import com.runiverse.running_service.application.scheduling.command.run.RunScheduledJobCommand;
import com.runiverse.running_service.application.scheduling.port.in.RunScheduledJobUsecase;
import com.runiverse.running_service.application.scheduling.port.out.CountOverdueMatchingRoomsPort;
import com.runiverse.running_service.application.scheduling.port.out.CountStuckJobsPort;
import com.runiverse.running_service.application.scheduling.port.out.LoadOverdueJobsPort;
import com.runiverse.running_service.application.scheduling.port.out.RecordJobFailurePort;
import com.runiverse.running_service.application.scheduling.port.out.RecordSchedulingMetricPort;
import com.runiverse.running_service.domain.scheduling.ScheduledJob;
import com.runiverse.running_service.domain.scheduling.vo.JobTarget;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobId;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobType;
import com.runiverse.running_service.support.LogCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("밀린 예약 다시 실행 단위 테스트")
class RedriveOverdueJobsHandlerTest {

    private static final Duration GRACE = Duration.ofSeconds(30);
    private static final int MAX_FAILURES = 5;
    private static final Duration MATCH_CLOSE_OFFSET = Duration.ofMinutes(10);
    private static final Duration INVITE_CLOSE_OFFSET = Duration.ofMinutes(1);
    private static final LocalDateTime EXECUTE_AT = LocalDateTime.of(2026, 12, 10, 18, 50);

    @Mock
    private LoadOverdueJobsPort loadOverdueJobsPort;
    @Mock
    private RunScheduledJobUsecase runScheduledJobUsecase;
    @Mock
    private RecordJobFailurePort recordJobFailurePort;
    @Mock
    private CountStuckJobsPort countStuckJobsPort;
    @Mock
    private CountOverdueMatchingRoomsPort countOverdueMatchingRoomsPort;
    @Mock
    private RecordSchedulingMetricPort recordSchedulingMetricPort;

    private RedriveOverdueJobsHandler handler;

    @BeforeEach
    void setUp() {
        MatchProperties matchProperties = new MatchProperties(
                MATCH_CLOSE_OFFSET, Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofHours(6),
                10, Duration.ofMinutes(20),
                LocalTime.of(18, 0), LocalTime.of(22, 0), Duration.ofMinutes(30), List.of(3_000, 5_000, 10_000));
        InviteProperties inviteProperties = new InviteProperties(
                Duration.ofMinutes(10), INVITE_CLOSE_OFFSET, 1_000, 42_195, 5);
        handler = new RedriveOverdueJobsHandler(loadOverdueJobsPort, runScheduledJobUsecase, recordJobFailurePort,
                countStuckJobsPort, countOverdueMatchingRoomsPort, recordSchedulingMetricPort,
                new SchedulingRedriveProperties(GRACE, MAX_FAILURES), matchProperties, inviteProperties);
    }

    @Test
    @DisplayName("시각이 grace만큼 지난 미실행 예약을 실패 상한 미만만 집어 하나씩 실행 핸들러로 다시 부른다")
    void redrivesOverdueJobs() {
        // given
        given(loadOverdueJobsPort.loadOverdue(any(), eq(MAX_FAILURES), eq(100))).willReturn(List.of(job(1L), job(2L)));
        LocalDateTime before = LocalDateTime.now();

        // when
        handler.redrive();

        // then -> 기준은 지금 − grace다
        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(loadOverdueJobsPort).loadOverdue(cutoff.capture(), anyInt(), anyInt());
        assertThat(cutoff.getValue()).isAfterOrEqualTo(before.minus(GRACE)).isBeforeOrEqualTo(LocalDateTime.now().minus(GRACE));
        verify(runScheduledJobUsecase).handle(new RunScheduledJobCommand(1L));
        verify(runScheduledJobUsecase).handle(new RunScheduledJobCommand(2L));
        verify(recordJobFailurePort, never()).recordFailure(any());
    }

    @Test
    @DisplayName("실행이 실패하면 실패를 따로 세고 WARN을 남긴 뒤 다음 예약을 돌린다")
    void countsFailureAndContinues() {
        // given
        given(loadOverdueJobsPort.loadOverdue(any(), anyInt(), anyInt())).willReturn(List.of(job(1L), job(2L)));
        doThrow(new IllegalStateException("DB 끊김")).when(runScheduledJobUsecase).handle(new RunScheduledJobCommand(1L));
        given(recordJobFailurePort.recordFailure(new ScheduledJobId(1L))).willReturn(1);
        LogCapture log = LogCapture.of(RedriveOverdueJobsHandler.class);

        try {
            // when
            handler.redrive();

            // then
            verify(runScheduledJobUsecase).handle(new RunScheduledJobCommand(2L));
            assertThat(log.messages(Level.WARN)).containsExactly(
                    "[예약] 밀린 예약 다시 실행 실패 - scheduledJobId=1, jobType=MATCH_CLOSE, targetId=125, failures=1");
            assertThat(log.events(Level.WARN).getFirst().getThrowableProxy()).isNotNull();
            assertThat(log.messages(Level.ERROR)).isEmpty();
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("실패가 상한에 닿으면 멈춘다고 ERROR를 남긴다 — 다음 주기부터는 집지 않는다")
    void logsStuckAtMaxFailures() {
        // given
        given(loadOverdueJobsPort.loadOverdue(any(), anyInt(), anyInt())).willReturn(List.of(job(1L)));
        doThrow(new IllegalStateException("DB 끊김")).when(runScheduledJobUsecase).handle(any());
        given(recordJobFailurePort.recordFailure(new ScheduledJobId(1L))).willReturn(MAX_FAILURES);
        LogCapture log = LogCapture.of(RedriveOverdueJobsHandler.class);

        try {
            // when
            handler.redrive();

            // then
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[예약] 밀린 예약 멈춤: 다시 실행해도 계속 실패 - scheduledJobId=1, jobType=MATCH_CLOSE, "
                            + "targetId=125, failures=5");
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("멈춘 예약 수와 마감 시각이 grace만큼 지나도 모집 중인 방 수를 지표로 남긴다 — 방 종류마다 마감 오프셋이 다르다")
    void recordsMetrics() {
        // given
        given(loadOverdueJobsPort.loadOverdue(any(), anyInt(), anyInt())).willReturn(List.of());
        given(countStuckJobsPort.countStuck(MAX_FAILURES)).willReturn(2L);
        given(countOverdueMatchingRoomsPort.countOverdue(any(), any())).willReturn(1L);

        // when
        handler.redrive();

        // then -> 마감 = 시작 − 오프셋이 기준 전이면 시작이 기준 + 오프셋 전이다
        ArgumentCaptor<LocalDateTime> cutoff = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(loadOverdueJobsPort).loadOverdue(cutoff.capture(), anyInt(), anyInt());
        verify(countOverdueMatchingRoomsPort).countOverdue(
                cutoff.getValue().plus(MATCH_CLOSE_OFFSET), cutoff.getValue().plus(INVITE_CLOSE_OFFSET));
        verify(recordSchedulingMetricPort).stuckJobs(2L);
        verify(recordSchedulingMetricPort).overdueMatchingRooms(1L);
    }

    private static ScheduledJob job(long id) {
        return ScheduledJob.builder()
                .scheduledJobId(id)
                .target(JobTarget.of(ScheduledJobType.MATCH_CLOSE, 125L))
                .executeAt(EXECUTE_AT)
                .build();
    }
}
