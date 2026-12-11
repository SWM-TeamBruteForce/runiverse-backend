package com.runiverse.running_service.integration_test.fake;

import com.runiverse.running_service.application.running.port.out.PublishRoomConfirmedPort;
import com.runiverse.running_service.application.running.port.out.RoomConfirmed;

import java.util.ArrayList;
import java.util.List;

// RoomConfirmedOutboxAdapter를 대신한다 — 아웃박스에 쓴 방 확정을 순서대로 모은다
public class InMemoryRoomConfirmedEvents implements PublishRoomConfirmedPort {

    private final List<RoomConfirmed> events = new ArrayList<>();

    @Override
    public void publishConfirmed(RoomConfirmed roomConfirmed) {
        events.add(roomConfirmed);
    }

    public List<RoomConfirmed> events() {
        return List.copyOf(events);
    }
}
