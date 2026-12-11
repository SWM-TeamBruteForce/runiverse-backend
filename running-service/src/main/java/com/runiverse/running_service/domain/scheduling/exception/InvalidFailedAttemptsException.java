package com.runiverse.running_service.domain.scheduling.exception;

import com.runiverse.running_service.domain.common.exception.BusinessException;
import com.runiverse.running_service.domain.common.exception.ScheduledJobErrorCode;

public class InvalidFailedAttemptsException extends BusinessException {

    public InvalidFailedAttemptsException() {
        super(ScheduledJobErrorCode.INVALID_FAILED_ATTEMPTS);
    }
}
