package com.runiverse.running_session.application.running.command.ready;

import com.runiverse.running_session.application.running.port.in.NotifyRunningReadyUsecase;
import com.runiverse.running_session.application.scheduling.ScheduledJobExecutor;
import com.runiverse.running_session.domain.scheduling.vo.JobTarget;
import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class RunningReadyExecutor implements ScheduledJobExecutor {

    private final NotifyRunningReadyUsecase notifyRunningReadyUsecase;

    @Override
    public ScheduledJobType type() {
        return ScheduledJobType.RUNNING_READY;
    }

    @Override
    public Optional<LocalDateTime> execute(JobTarget target) {
        notifyRunningReadyUsecase.handle(new NotifyRunningReadyCommand(target.idAsLong()));
        return Optional.empty();
    }
}
