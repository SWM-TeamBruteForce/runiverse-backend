package com.runiverse.running_session.domain.running.metric.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningMetricErrorCode;

public class TemperatureOutOfRangeException extends BusinessException {

    public TemperatureOutOfRangeException() {
        super(RunningMetricErrorCode.TEMPERATURE_OUT_OF_RANGE);
    }
}
