package com.runiverse.running_session.domain.running.metric.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningMetricErrorCode;

public class CaloriesRequiredException extends BusinessException {

    public CaloriesRequiredException() {
        super(RunningMetricErrorCode.CALORIES_REQUIRED);
    }
}
