package com.runiverse.running_session.application.running.command.start;

import java.util.UUID;

// userId는 토큰에서, runningRoomId는 RUNNING_START 본문에서 온다
public record StartRunningCommand(UUID userId, Long runningRoomId) {
}
