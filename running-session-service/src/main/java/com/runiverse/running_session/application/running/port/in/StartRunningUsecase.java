package com.runiverse.running_session.application.running.port.in;

import com.runiverse.running_session.application.running.command.start.StartRunningCommand;
import com.runiverse.running_session.application.running.command.start.StartRunningResult;

// RUNNING_START — 첫 진입과 다시 붙기를 함께 맡는다(api-spec 5-D)
public interface StartRunningUsecase {

    StartRunningResult handle(StartRunningCommand command);
}
