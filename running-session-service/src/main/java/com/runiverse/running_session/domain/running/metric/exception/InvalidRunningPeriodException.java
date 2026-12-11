package com.runiverse.running_session.domain.running.metric.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningMetricErrorCode;

public class InvalidRunningPeriodException extends BusinessException {

    public InvalidRunningPeriodException() {
        super(RunningMetricErrorCode.INVALID_RUNNING_PERIOD);
    }
}
