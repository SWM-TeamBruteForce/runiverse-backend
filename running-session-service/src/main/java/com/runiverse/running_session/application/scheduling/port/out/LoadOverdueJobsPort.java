package com.runiverse.running_session.application.scheduling.port.out;

import com.runiverse.running_session.domain.scheduling.ScheduledJob;

import java.time.LocalDateTime;
import java.util.List;

public interface LoadOverdueJobsPort {

    // 시각이 dueBefore보다 앞인데 아직 실행되지 않은 예약 — 오래된 것부터 limit개
    List<ScheduledJob> loadOverdue(LocalDateTime dueBefore, int limit);
}
