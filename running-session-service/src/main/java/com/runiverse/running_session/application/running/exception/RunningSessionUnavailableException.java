package com.runiverse.running_session.application.running.exception;

import com.runiverse.running_session.application.common.exception.BusinessException;
import com.runiverse.running_session.application.common.exception.RunningErrorCode;

public class RunningSessionUnavailableException extends BusinessException {

    public RunningSessionUnavailableException() {
        super(RunningErrorCode.RUNNING_SESSION_UNAVAILABLE);
    }
}
