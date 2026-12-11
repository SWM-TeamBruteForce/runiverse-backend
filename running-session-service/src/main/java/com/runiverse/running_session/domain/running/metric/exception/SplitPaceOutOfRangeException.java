package com.runiverse.running_session.domain.running.metric.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningMetricErrorCode;

public class SplitPaceOutOfRangeException extends BusinessException {

    public SplitPaceOutOfRangeException() {
        super(RunningMetricErrorCode.SPLIT_PACE_OUT_OF_RANGE);
    }
}
