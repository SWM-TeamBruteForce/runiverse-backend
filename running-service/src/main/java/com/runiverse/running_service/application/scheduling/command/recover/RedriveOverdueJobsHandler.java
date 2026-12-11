package com.runiverse.running_service.application.scheduling.command.recover;

import com.runiverse.running_service.application.match.common.InviteProperties;
import com.runiverse.running_service.application.match.common.MatchProperties;
import com.runiverse.running_service.application.scheduling.command.run.RunScheduledJobCommand;
import com.runiverse.running_service.application.scheduling.port.in.RedriveOverdueJobsUsecase;
import com.runiverse.running_service.application.scheduling.port.in.RunScheduledJobUsecase;
import com.runiverse.running_service.application.scheduling.port.out.CountOverdueMatchingRoomsPort;
import com.runiverse.running_service.application.scheduling.port.out.CountStuckJobsPort;
import com.runiverse.running_service.application.scheduling.port.out.LoadOverdueJobsPort;
import com.runiverse.running_service.application.scheduling.port.out.RecordJobFailurePort;
import com.runiverse.running_service.application.scheduling.port.out.RecordSchedulingMetricPort;
import com.runiverse.running_service.domain.scheduling.ScheduledJob;
import com.runiverse.running_service.domain.scheduling.vo.JobTarget;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

// 밀린 예약 다시 돌리기(D-99 · D-128) — 타이머는 인스턴스 메모리라 그 인스턴스가 죽거나 실행이 실패하면 예약이 남는다.
// 마감이 빠진 방은 강제 종료 예약이 6시간 뒤 정리하지만(D-135) 그때까지 러닝을 못 하므로 마감을 먼저 다시 돌린다.
// 모든 인스턴스에서 돌아도 실행 핸들러가 행을 잠그고 markSent로 하나만 통과시킨다. 트랜잭션은 예약마다 실행 핸들러가 연다
@Slf4j
@Service
@RequiredArgsConstructor
public class RedriveOverdueJobsHandler implements RedriveOverdueJobsUsecase {

    // 한 번에 보는 건수 — 남은 건은 다음 주기가 본다
    static final int BATCH_SIZE = 100;

    private final LoadOverdueJobsPort loadOverdueJobsPort;
    private final RunScheduledJobUsecase runScheduledJobUsecase;
    private final RecordJobFailurePort recordJobFailurePort;
    private final CountStuckJobsPort countStuckJobsPort;
    private final CountOverdueMatchingRoomsPort countOverdueMatchingRoomsPort;
    private final RecordSchedulingMetricPort recordSchedulingMetricPort;
    private final SchedulingRedriveProperties properties;
    private final MatchProperties matchProperties;
    private final InviteProperties inviteProperties;

    @Override
    public void redrive() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime overdueBefore = now.minus(properties.grace());
        List<ScheduledJob> overdue = loadOverdueJobsPort.loadOverdue(overdueBefore, properties.maxFailures(), BATCH_SIZE);
        for (ScheduledJob job : overdue) {
            redriveOne(job);
        }
        recordSchedulingMetricPort.stuckJobs(countStuckJobsPort.countStuck(properties.maxFailures()));
        // 마감 시각(시작 − 마감 오프셋)이 overdueBefore 전인 방 — 시작 시각 기준으로 바꿔 넘긴다
        recordSchedulingMetricPort.overdueMatchingRooms(countOverdueMatchingRoomsPort.countOverdue(
                overdueBefore.plus(matchProperties.closeOffset()), overdueBefore.plus(inviteProperties.closeOffset())));
    }

    // 한 건이 실패해도 나머지는 돌린다. 실패는 실행과 따로 세어 maxFailures에 닿으면 더 집지 않는다
    private void redriveOne(ScheduledJob job) {
        ScheduledJobId jobId = job.getScheduledJobId().orElseThrow();
        JobTarget target = job.getTarget();
        log.info("[예약] 밀린 예약 다시 실행 - scheduledJobId={}, jobType={}, targetId={}, executeAt={}",
                jobId.value(), target.type(), target.id(), job.getExecuteAt());
        try {
            runScheduledJobUsecase.handle(new RunScheduledJobCommand(jobId.value()));
        } catch (RuntimeException e) {
            int failures = recordJobFailurePort.recordFailure(jobId);
            if (failures >= properties.maxFailures()) {
                log.error("[예약] 밀린 예약 멈춤: 다시 실행해도 계속 실패 - scheduledJobId={}, jobType={}, targetId={}, "
                        + "failures={}", jobId.value(), target.type(), target.id(), failures, e);
            } else {
                log.warn("[예약] 밀린 예약 다시 실행 실패 - scheduledJobId={}, jobType={}, targetId={}, failures={}",
                        jobId.value(), target.type(), target.id(), failures, e);
            }
        }
    }
}
