package com.runiverse.running_session.infrastructure.redis.running;

public record RunningRoomMessage(RunningRoomMessageType type, Object data) {
}
