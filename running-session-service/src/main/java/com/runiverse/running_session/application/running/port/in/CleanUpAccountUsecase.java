package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.accountcleanup.CleanUpAccountCommand;

public interface CleanUpAccountUsecase {

    void handle(CleanUpAccountCommand command);
}
