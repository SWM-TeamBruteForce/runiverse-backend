package com.runiverse.running_session.infrastructure.redis.running;

// 방 채널을 건너는 대기 멤버 변화 — 목록은 받는 인스턴스가 방을 다시 읽어 만든다(사진 주소도 그쪽이 서명한다)
public record MembersMessage(Long runningRoomId) {
}
