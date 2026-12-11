package com.runiverse.running_session.application.running.command.combo;

import com.runiverse.running_session.application.running.port.out.RunningComboUpdate;

public record BroadcastRunningComboCommand(Long runningRoomId, RunningComboUpdate update) {

}
