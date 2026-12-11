package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.combo.StartRunningComboCommand;

public interface StartRunningComboUsecase {

    void handle(StartRunningComboCommand command);
}
