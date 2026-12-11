package com.runiverse.running_session.application.running.port.out;

import java.time.Instant;
import java.util.UUID;

public interface PublishSupersedePort {

    // 이 사용자의 진짜 연결은 winnerSessionId 하나라고 다른 인스턴스들에게 알린다.
    // 등록 시각을 함께 실어 통지보다 늦게 붙은 연결은 닫히지 않게 한다(D-118 3)
    void publish(UUID userId, Long runningRoomId, String winnerSessionId, Instant winnerRegisteredAt);
}
