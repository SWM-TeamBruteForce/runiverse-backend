package com.runiverse.running_service.application.common.port.out;

import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobType;

import java.time.LocalDateTime;
import java.util.Set;

// 걸어 둔 예약을 돌리지 않게 한다 — 세션이 맡은 방의 러닝 예약을 메인이 돌리지 않으려고 모집 마감이 쓴다(D-135)
public interface CancelScheduledJobsPort {

    // 대상의 아직 실행되지 않은 예약을 실행됨으로 적는다 — 돌지 않았으므로 보통 실행 시각이 예약 시각보다 이르다.
    // 부르는 쪽의 트랜잭션에 묶인다 — 그 트랜잭션이 롤백되면 예약도 살아난다
    void cancel(Set<ScheduledJobType> types, Long targetId, LocalDateTime cancelledAt);
}
