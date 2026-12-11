package com.runiverse.running_service.application.scheduling.port.out;

import com.runiverse.running_service.domain.scheduling.ScheduledJob;

import java.time.LocalDateTime;
import java.util.List;

public interface LoadOverdueJobsPort {

    // executeBefore 전이 시각인데 실행되지 않았고 실패가 maxFailures 미만인 예약 — 시각이 이른 순으로 limit개, 잠그지 않는다
    List<ScheduledJob> loadOverdue(LocalDateTime executeBefore, int maxFailures, int limit);
}
