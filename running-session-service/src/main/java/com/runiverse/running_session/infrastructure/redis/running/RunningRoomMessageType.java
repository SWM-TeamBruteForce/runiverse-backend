package com.runiverse.running_session.infrastructure.redis.running;

// 세션 방 채널(RunningChannel)이 나르는 종류 — 메인과 같다
public enum RunningRoomMessageType {
    SUPERSEDE,
    PROGRESS,
    COMBO,
    // 곧 시작 통지(D-122) — 한 번뿐이라 작은 줄로 보낸다
    READY,
    // 대기 멤버 변화(D-123) — 방 번호만 싣고 받는 인스턴스가 방을 다시 읽는다
    MEMBERS,
    // 탈퇴한 사용자의 연결 닫기(D-89) — 한 번뿐이라 작은 줄로 보낸다
    ACCOUNT_CLOSE
}
