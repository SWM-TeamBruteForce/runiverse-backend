package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.members.BroadcastRunningMembersCommand;

public interface BroadcastRunningMembersUsecase {

    void handle(BroadcastRunningMembersCommand command);
}
