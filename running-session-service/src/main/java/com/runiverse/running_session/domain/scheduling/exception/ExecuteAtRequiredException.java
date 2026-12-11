package com.runiverse.running_session.domain.scheduling.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.ScheduledJobErrorCode;

public class ExecuteAtRequiredException extends BusinessException {

    public ExecuteAtRequiredException() {
        super(ScheduledJobErrorCode.EXECUTE_AT_REQUIRED);
    }
}
