package com.runiverse.running_session.domain.scheduling.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.ScheduledJobErrorCode;

public class InvalidSentAtException extends BusinessException {

    public InvalidSentAtException() {
        super(ScheduledJobErrorCode.INVALID_SENT_AT);
    }
}
