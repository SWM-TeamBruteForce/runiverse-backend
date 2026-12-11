package com.runiverse.running_service.application.running.port.out;

// 방 확정을 세션에 알린다 — 확정 트랜잭션 안에서 불러 방 상태와 함께 커밋되게 한다(아웃박스)
public interface PublishRoomConfirmedPort {

    void publishConfirmed(RoomConfirmed roomConfirmed);
}
