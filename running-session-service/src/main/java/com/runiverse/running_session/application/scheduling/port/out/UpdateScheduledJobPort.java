package com.runiverse.running_session.application.scheduling.port.out;

import com.runiverse.running_session.domain.scheduling.ScheduledJob;

public interface UpdateScheduledJobPort {

    void update(ScheduledJob job);
}
