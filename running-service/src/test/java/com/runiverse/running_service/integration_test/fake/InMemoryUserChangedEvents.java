package com.runiverse.running_service.integration_test.fake;

import com.runiverse.running_service.application.user.port.out.PublishUserChangedPort;
import com.runiverse.running_service.domain.common.vo.UserId;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

// UserChangedOutboxAdapter를 대신한다 — 아웃박스에 쓴 사용자 변경을 순서대로 모은다
public class InMemoryUserChangedEvents implements PublishUserChangedPort {

    public record Event(UUID userId, String nickname, String profileImageKey) {
    }

    private final List<Event> events = new ArrayList<>();
    private final List<UUID> deletedUserIds = new ArrayList<>();

    @Override
    public void publishChanged(UserId userId, String nickname, String profileImageKey) {
        events.add(new Event(userId.value(), nickname, profileImageKey));
    }

    @Override
    public void publishDeleted(UserId userId) {
        deletedUserIds.add(userId.value());
    }

    // 탈퇴 끝(deleted)으로 알린 사용자
    public List<UUID> deletedUserIds() {
        return List.copyOf(deletedUserIds);
    }

    public List<Event> events() {
        return List.copyOf(events);
    }
}
