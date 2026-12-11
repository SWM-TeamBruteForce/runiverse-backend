package com.runiverse.running_session.infrastructure.redis.running;

import java.time.Instant;
import java.util.UUID;

// 새 연결이 이겼다는 통지 — 이 sessionId만 남기고, 이 시각보다 먼저 붙은 같은 사용자의 다른 연결은 닫는다(D-118 3)
public record RunningSupersedeMessage(UUID userId, String winnerSessionId, Instant winnerRegisteredAt) {
}
