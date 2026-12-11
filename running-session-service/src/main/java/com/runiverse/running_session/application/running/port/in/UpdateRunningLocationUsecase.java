package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.location.UpdateRunningLocationCommand;
import com.runiverse.running_session.application.running.command.location.UpdateRunningLocationResult;

public interface UpdateRunningLocationUsecase {

    UpdateRunningLocationResult handle(UpdateRunningLocationCommand command);
}
