package com.runiverse.running_session.application.running.port.out;

import java.time.LocalDateTime;

// 곧 시작 통지를 방 채널로 내보낸다 — 인스턴스마다 자기 연결에 보낸다(D-122).
// 실패해도 던지지 않는다 — 앱은 통지를 못 받아도 시작 시각에 스스로 시작한다(api-spec 5-C)
public interface PublishRunningReadyPort {

    void publish(Long runningRoomId, LocalDateTime scheduledStartAt);
}
