package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.combo.BroadcastRunningComboCommand;

public interface BroadcastRunningComboUsecase {

    void handle(BroadcastRunningComboCommand command);
}
