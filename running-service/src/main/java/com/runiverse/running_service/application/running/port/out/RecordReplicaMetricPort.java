package com.runiverse.running_service.application.running.port.out;

import java.time.Instant;

// 세션이 보낸 결과를 메인 사본에 반영한 시간을 잰다 — 메트릭 이름·태그는 구현체가 정한다.
// 종료 뒤 최종 일관 창(함께 뛴 사람 결과 · 기록 탭이 늦게 보이는 시간)의 길이를 본다
public interface RecordReplicaMetricPort {

    // 반영 트랜잭션이 끝날 때마다 한 번 — 커밋이면 성공, 롤백이면 실패(다시 받거나 보관된다).
    // 같은 이벤트를 다시 받아 inbox가 거른 것은 부르지 않는다
    void applied(ReplicaEvent event, Instant occurredAt, Instant completedAt, boolean success);
}
