package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class InvalidRouteRangeException extends BusinessException {

    public InvalidRouteRangeException() {
        super(RunningRecordErrorCode.INVALID_ROUTE_RANGE);
    }
}
