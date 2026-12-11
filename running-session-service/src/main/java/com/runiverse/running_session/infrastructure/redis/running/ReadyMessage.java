package com.runiverse.running_session.infrastructure.redis.running;

import java.time.LocalDateTime;

// 방 채널을 건너는 곧 시작 통지 — 남은 시간은 받는 인스턴스가 보내는 순간에 잰다
public record ReadyMessage(Long runningRoomId, LocalDateTime scheduledStartAt) {
}
