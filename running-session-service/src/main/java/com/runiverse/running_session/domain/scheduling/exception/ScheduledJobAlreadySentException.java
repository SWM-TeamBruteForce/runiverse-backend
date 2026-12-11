package com.runiverse.running_session.domain.scheduling.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.ScheduledJobErrorCode;

public class ScheduledJobAlreadySentException extends BusinessException {

    public ScheduledJobAlreadySentException() {
        super(ScheduledJobErrorCode.SCHEDULED_JOB_ALREADY_SENT);
    }
}
