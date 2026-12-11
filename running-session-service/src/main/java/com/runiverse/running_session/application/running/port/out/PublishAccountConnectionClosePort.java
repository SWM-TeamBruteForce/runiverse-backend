package com.runiverse.running_session.application.running.port.out;

import java.util.UUID;

// 탈퇴한 사용자의 연결을 모든 인스턴스에서 닫게 한다 — 그 사용자가 붙어 있을 방의 채널로 보낸다(D-89)
public interface PublishAccountConnectionClosePort {

    void publish(Long runningRoomId, UUID userId);
}
