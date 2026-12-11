package com.runiverse.running_session.infrastructure.redis.scheduling;

import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;

import java.time.LocalDateTime;

public record ScheduledJobMessage(Long scheduledJobId, ScheduledJobType type,
                                  String targetId, LocalDateTime executeAt) {

}
