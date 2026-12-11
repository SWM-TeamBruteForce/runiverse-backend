package com.runiverse.running_session.application.running.command.ready;

import java.time.LocalDateTime;

public record BroadcastRunningReadyCommand(Long runningRoomId, LocalDateTime scheduledStartAt) {
}
