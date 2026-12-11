package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.roomstart.StartRunningRoomCommand;

public interface StartRunningRoomUsecase {

    void handle(StartRunningRoomCommand command);
}
