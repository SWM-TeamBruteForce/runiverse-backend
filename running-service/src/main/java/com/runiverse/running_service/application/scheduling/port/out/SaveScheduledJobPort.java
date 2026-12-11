package com.runiverse.running_service.application.scheduling.port.out;

import com.runiverse.running_service.domain.scheduling.ScheduledJob;

public interface SaveScheduledJobPort {

    // 대상 생성과 같은 트랜잭션에서 부른다 — 커밋되면 예약도 함께 남는다.
    // 같은 (타입, 대상)이 이미 있으면 기존 예약을 그대로 돌려준다 — 처음 예약은 대상마다 한 번이다
    ScheduledJob save(ScheduledJob job);

    // 끝나지 않은 작업의 다음 시도를 새 행으로 넣는다 — 선점한 실행 트랜잭션 안에서만 부른다.
    // 같은 대상의 행이 이미 있으므로 save()처럼 대상으로 찾지 않는다
    ScheduledJob saveRetry(ScheduledJob job);
}
