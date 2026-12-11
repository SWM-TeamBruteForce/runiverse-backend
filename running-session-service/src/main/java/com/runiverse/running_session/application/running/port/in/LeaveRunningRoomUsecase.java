package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.leave.LeaveRunningRoomCommand;

public interface LeaveRunningRoomUsecase {

    void handle(LeaveRunningRoomCommand command);
}
