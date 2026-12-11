package com.runiverse.running_session.application.running.port.out;

import java.time.Instant;

// 방 확정을 받아 러닝 DB에 넣기까지 걸린 시간을 잰다 — 메트릭 이름 · 태그는 구현체가 정한다(D-101 · D-129).
// 메인 커넥터가 이벤트를 처리한 때부터 세션 트랜잭션이 끝날 때까지라, CDC · Kafka · 세션 컨슈머가 밀린 만큼 늘어난다
public interface RecordRoomConfirmedMetricPort {

    // 처리 트랜잭션이 끝날 때마다 한 번 — 커밋이면 성공, 롤백이면 실패(다시 받거나 보관된다).
    // 같은 이벤트를 다시 받아 inbox가 거른 것은 부르지 않는다
    void confirmed(Instant occurredAt, Instant completedAt, boolean success);
}
