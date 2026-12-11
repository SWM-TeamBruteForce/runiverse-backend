package com.runiverse.running_session.application.running.command.leave;

import java.util.UUID;

public record LeaveRunningRoomCommand(UUID userId, Long runningRoomId) {
}
