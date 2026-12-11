package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.ready.NotifyRunningReadyCommand;

public interface NotifyRunningReadyUsecase {

    void handle(NotifyRunningReadyCommand command);
}
