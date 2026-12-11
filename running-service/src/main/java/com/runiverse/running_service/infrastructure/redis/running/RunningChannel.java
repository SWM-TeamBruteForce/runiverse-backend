package com.runiverse.running_service.infrastructure.redis.running;

import java.util.Optional;

public final class RunningChannel {

    // 모든 인스턴스가 상시 구독 하는 고정 채널
    private static final String PROGRESS_PREFIX = "running:room:";

    // 방마다 채널이 갈린다 - 참가자를 든 인스턴스만 구독
    public static String room(Long runningRoomId) {
        return PROGRESS_PREFIX + runningRoomId;
    }

    // room()의 반대 — 방 채널이 아니거나 번호가 깨졌으면 비어 있다
    public static Optional<Long> roomIdOf(String channel) {
        if (!channel.startsWith(PROGRESS_PREFIX)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.valueOf(channel.substring(PROGRESS_PREFIX.length())));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private RunningChannel() {
    }
}
