package com.runiverse.running_session.domain.running.metric.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningMetricErrorCode;

public class TemperatureRequiredException extends BusinessException {

    public TemperatureRequiredException() {
        super(RunningMetricErrorCode.TEMPERATURE_REQUIRED);
    }
}
