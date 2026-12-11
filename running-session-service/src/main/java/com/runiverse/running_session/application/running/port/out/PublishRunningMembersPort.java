package com.runiverse.running_session.application.running.port.out;

// 대기 멤버가 바뀌었다고 방 채널로 알린다 — 인스턴스마다 방을 다시 읽어 자기 연결에 보낸다.
// 실패해도 던지지 않는다 — 이탈은 이미 커밋됐고, 앱은 다음 대기 입장 · 시작 ack에서 목록을 다시 받는다
public interface PublishRunningMembersPort {

    void publish(Long runningRoomId);
}
