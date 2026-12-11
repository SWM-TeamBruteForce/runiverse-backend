package com.runiverse.running_session.domain.running.metric.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningMetricErrorCode;

public class CadenceOutOfRangeException extends BusinessException {

    public CadenceOutOfRangeException() {
        super(RunningMetricErrorCode.CADENCE_OUT_OF_RANGE);
    }
}
