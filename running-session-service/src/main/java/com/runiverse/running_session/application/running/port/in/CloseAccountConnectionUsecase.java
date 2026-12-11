package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.session.CloseAccountConnectionCommand;

public interface CloseAccountConnectionUsecase {

    void handle(CloseAccountConnectionCommand command);
}
