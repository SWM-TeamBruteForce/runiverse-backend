package com.runiverse.running_session.domain.running.metric.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningMetricErrorCode;

public class RunningPeriodRequiredException extends BusinessException {

    public RunningPeriodRequiredException() {
        super(RunningMetricErrorCode.RUNNING_PERIOD_REQUIRED);
    }
}
