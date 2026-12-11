package com.runiverse.running_session.application.scheduling.command.sweep;

import com.runiverse.running_session.application.scheduling.command.run.RunScheduledJobCommand;
import com.runiverse.running_session.application.scheduling.port.in.RunScheduledJobUsecase;
import com.runiverse.running_session.application.scheduling.port.in.SweepOverdueJobsUsecase;
import com.runiverse.running_session.application.scheduling.port.out.LoadOverdueJobsPort;
import com.runiverse.running_session.application.scheduling.RunningScheduleSweepProperties;
import com.runiverse.running_session.domain.scheduling.ScheduledJob;
import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

// 시각이 유예만큼 지났는데 실행되지 않은 예약을 다시 돌린다 — 실행은 RunScheduledJobHandler가 각자의 트랜잭션에서 한다.
// 인스턴스마다 돌지만 행 잠금 + is_sent로 한 번만 실행된다. 유예는 제때 깬 타이머와 겹치지 않게 둔다
@Slf4j
@Service
@RequiredArgsConstructor
public class SweepOverdueJobsHandler implements SweepOverdueJobsUsecase {

    private final LoadOverdueJobsPort loadOverdueJobsPort;
    private final RunScheduledJobUsecase runScheduledJobUsecase;
    private final RunningScheduleSweepProperties properties;

    @Override
    public void sweep() {
        List<ScheduledJob> overdue = loadOverdueJobsPort.loadOverdue(
                LocalDateTime.now().minus(properties.sweepGrace()), properties.sweepBatchSize());
        if (overdue.isEmpty()) {
            return;
        }
        log.warn("[예약] 밀린 예약 다시 실행 - overdueCount={}", overdue.size());
        for (ScheduledJob job : overdue) {
            Long jobId = job.getScheduledJobId().map(ScheduledJobId::value).orElseThrow();
            try {
                runScheduledJobUsecase.handle(new RunScheduledJobCommand(jobId));
            } catch (RuntimeException e) {
                // 한 건이 터져도 나머지는 돈다 — 터진 건은 되돌아가 다음 주기에 다시 온다
                log.error("[예약] 밀린 예약 실행 실패: 처리하지 못한 예외 - scheduledJobId={}", jobId, e);
            }
        }
    }
}
