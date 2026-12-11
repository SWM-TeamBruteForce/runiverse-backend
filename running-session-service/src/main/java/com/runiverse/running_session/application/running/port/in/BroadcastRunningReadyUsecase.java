package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.ready.BroadcastRunningReadyCommand;

public interface BroadcastRunningReadyUsecase {

    void handle(BroadcastRunningReadyCommand command);
}
