package com.runiverse.running_session.infrastructure.redis.running;

import java.util.Optional;

// 러닝 방 채널 — 참가자를 든 인스턴스만 구독한다. 옛 엔진의 running:room:*과 갈리게 세션 접두어를 쓴다(D-118 1)
public final class RunningChannel {

    private static final String ROOM_PREFIX = "running-session:room:";

    public static String room(Long runningRoomId) {
        return ROOM_PREFIX + runningRoomId;
    }

    // room()의 반대 — 방 채널이 아니거나 번호가 깨졌으면 비어 있다
    public static Optional<Long> roomIdOf(String channel) {
        if (!channel.startsWith(ROOM_PREFIX)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.valueOf(channel.substring(ROOM_PREFIX.length())));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private RunningChannel() {
    }
}
