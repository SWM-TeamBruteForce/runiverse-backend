package com.runiverse.running_session.application.running.exception;

import com.runiverse.running_session.application.common.exception.BusinessException;
import com.runiverse.running_session.application.common.exception.RunningErrorCode;

public class RunningTrackUnavailableException extends BusinessException {

    public RunningTrackUnavailableException() {
        super(RunningErrorCode.RUNNING_TRACK_UNAVAILABLE);
    }
}
