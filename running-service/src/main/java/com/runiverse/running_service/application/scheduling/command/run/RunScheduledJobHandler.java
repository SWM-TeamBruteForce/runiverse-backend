package com.runiverse.running_service.application.scheduling.command.run;

import com.runiverse.running_service.application.scheduling.ScheduledJobExecutor;
import com.runiverse.running_service.application.scheduling.command.schedule.ScheduledJobCreatedEvent;
import com.runiverse.running_service.application.scheduling.port.in.RunScheduledJobUsecase;
import com.runiverse.running_service.application.scheduling.port.out.LockScheduledJobPort;
import com.runiverse.running_service.application.scheduling.port.out.SaveScheduledJobPort;
import com.runiverse.running_service.application.scheduling.port.out.UpdateScheduledJobPort;
import com.runiverse.running_service.domain.scheduling.ScheduledJob;
import com.runiverse.running_service.domain.scheduling.vo.JobTarget;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobId;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobType;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

// 예약을 선점하고 타입별 실행기로 넘긴다.
// 선점과 실행이 한 트랜잭션이다 — 실행이 터지면 is_sent도 함께 롤백돼
// 잠금을 기다리던 인스턴스가 정상적으로 다시 시도한다.
// 실행기가 끝나지 않았다고 답하면 이 예약은 실행으로 적고 그 시각의 새 예약을 넣는다(D-83).
// 이 길을 쓰던 강제 종료는 D-140에 지웠다 — 지금 실행기(마감 · 리마인더)는 늘 한 번으로 끝난다
@Slf4j
@Service
@Transactional
public class RunScheduledJobHandler implements RunScheduledJobUsecase {

    private final LockScheduledJobPort lockScheduledJobPort;
    private final UpdateScheduledJobPort updateScheduledJobPort;
    private final SaveScheduledJobPort saveScheduledJobPort;
    private final ApplicationEventPublisher eventPublisher;
    private final Map<ScheduledJobType, ScheduledJobExecutor> executors;

    public RunScheduledJobHandler(LockScheduledJobPort lockScheduledJobPort,
                                  UpdateScheduledJobPort updateScheduledJobPort,
                                  SaveScheduledJobPort saveScheduledJobPort,
                                  ApplicationEventPublisher eventPublisher,
                                  List<ScheduledJobExecutor> executors) {
        this.lockScheduledJobPort = lockScheduledJobPort;
        this.updateScheduledJobPort = updateScheduledJobPort;
        this.saveScheduledJobPort = saveScheduledJobPort;
        this.eventPublisher = eventPublisher;
        this.executors = executors.stream()
                .collect(Collectors.toMap(ScheduledJobExecutor::type, Function.identity()));
    }

    @Override
    public void handle(RunScheduledJobCommand command) {
        // 1. 여러 인스턴스가 같은 예약을 타이머로 들고 있다 — 잠그고 다시 읽어야 하나만 통과한다.
        // 잠그지 않으면 둘 다 sent=false를 보고 함께 지나간다
        Optional<ScheduledJob> locked =
                lockScheduledJobPort.lockById(new ScheduledJobId(command.scheduledJobId()));
        if (locked.isEmpty()) {
            log.warn("[예약] 예약 실행 건너뜀: 예약 없음 - scheduledJobId={}", command.scheduledJobId());
            return;
        }
        ScheduledJob job = locked.get();
        // 2. 남이 먼저 이겼다. markSent()가 던지기 전에 조용히 빠진다
        if (job.isSent()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        // 3. 타이머가 행의 시각보다 일찍 깨웠다 — 운영에서 execute_at을 뒤로 옮긴 행을 옛 시각의 타이머가
        //    깨운 경우다. 다시 건 예약은 새 행이라 여기로 오지 않는다
        if (!job.isDue(now)) {
            return;
        }
        job.markSent(now);
        JobTarget target = job.getTarget();
        Optional<LocalDateTime> retryAt = executorOf(target.type()).execute(target);
        updateScheduledJobPort.update(job);
        // 4. 끝나지 않았다 — 이 행은 실행 이력으로 두고 다음 시각의 새 행을 같은 트랜잭션에 넣는다.
        //    실행 전에 걸어 두는 것과 같다: 커밋되면 이 실행의 뒷일(워커)이 도중에 죽어도 그 시각에 누군가 다시 깬다.
        //    새 ID라 다른 인스턴스는 새 타이머를 걸고, 늦게 깬 옛 타이머는 실행된 이 행을 보고 빠진다
        retryAt.ifPresent(at -> eventPublisher.publishEvent(
                new ScheduledJobCreatedEvent(saveScheduledJobPort.saveRetry(job.retryAt(at)))));
    }

    private ScheduledJobExecutor executorOf(ScheduledJobType type) {
        ScheduledJobExecutor executor = executors.get(type);
        if (executor == null) {
            // 타입을 추가하고 실행기를 빠뜨린 경우다 — 컴파일러가 못 잡는 자리라 여기서 세운다
            throw new IllegalStateException("예약 타입의 실행기가 없다 — type=" + type);
        }
        return executor;
    }
}
