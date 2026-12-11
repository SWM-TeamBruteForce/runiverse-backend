package com.runiverse.running_service.domain.running.engine.vo;

// 확정된 방을 누가 돌리는가 — 메인 DB 설정 행 하나로 정한다(D-102).
// 마감 · 혼자 달리기 생성 트랜잭션에서 한 번 읽고, 그 방은 끝까지 그 엔진이 돈다(D-99)
public enum RunningEngine {

    // 옛 엔진 — 메인이 예약을 걸고 시작 · 끝내기를 한다. 방 확정 이벤트를 쓰지 않는다
    LEGACY,
    // 러닝 세션 — 메인은 방 확정 이벤트(14-1)만 쓰고, 세션이 같은 방을 받아 예약 · 시작 · 끝내기를 한다
    SESSION;

    public boolean isSession() {
        return this == SESSION;
    }
}
