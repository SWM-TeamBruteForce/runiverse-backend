package com.runiverse.running_session.infrastructure.redis.scheduling;

public final class ScheduleChannel {

    // 방마다 나뉘는 방 채널과 달리 하나다 — 모든 인스턴스가 모든 예약을 들어야 한다.
    // 세션 Redis의 접두어(D-118)를 붙인다 — 메인 schedule:job과 다른 Redis지만 이름으로도 가른다(D-29)
    public static final String JOB = "running-session:schedule:job";

    private ScheduleChannel() {
    }
}
