package com.runiverse.running_session.application.scheduling.port.out;

import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;

import java.time.LocalDateTime;

// 예약을 건다 — 대상을 넣는 트랜잭션에서 부른다. 같은 (종류, 대상, 시각)이 이미 있으면 아무것도 하지 않는다.
// 커밋 뒤 타이머를 걸고 다른 인스턴스에 퍼뜨린다(ScheduleJobHandler)
public interface ScheduleJobPort {

    void schedule(ScheduledJobType type, Long targetId, LocalDateTime executeAt);
}
