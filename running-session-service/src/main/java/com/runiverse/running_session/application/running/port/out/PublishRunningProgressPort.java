package com.runiverse.running_session.application.running.port.out;

public interface PublishRunningProgressPort {

    // 방 채널로 내보낸다 — 참가자를 든 인스턴스들이 받아 각자의 연결에 밀어 넣는다.
    // 실패해도 던지지 않는다: 진행 표시는 다음 배치 · 다음 상태 변경이 다시 나른다
    void publish(Long runningRoomId, RunningProgress progress);
}
