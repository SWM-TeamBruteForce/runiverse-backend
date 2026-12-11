package com.runiverse.running_session.application.scheduling.port.out;

import com.runiverse.running_session.domain.scheduling.ScheduledJob;

public interface SaveScheduledJobPort {

    // 대상 생성과 같은 트랜잭션에서 부른다 — 커밋되면 예약도 함께 남는다.
    // 같은 (타입, 대상, 시각)이 이미 있으면 기존 예약을 그대로 돌려준다 — 같은 방 확정을 두 번 받아도 하나다
    ScheduledJob save(ScheduledJob job);

    // 끝나지 않은 작업의 다음 시도를 새 행으로 넣는다 — 선점한 실행 트랜잭션 안에서만 부른다.
    // 시각이 달라 새 행이다 — 같은 시각의 행이 있으면 UNIQUE에 걸려 실행 트랜잭션이 되돌아간다
    ScheduledJob saveRetry(ScheduledJob job);
}
