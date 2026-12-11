package com.runiverse.running_session.application.running.command.progress;

import com.runiverse.running_session.application.running.port.out.RunningProgress;

public record BroadcastRunningProgressCommand(Long runningRoomId, RunningProgress progress) {
}
