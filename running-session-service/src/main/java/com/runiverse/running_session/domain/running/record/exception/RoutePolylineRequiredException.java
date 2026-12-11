package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class RoutePolylineRequiredException extends BusinessException {

    public RoutePolylineRequiredException() {
        super(RunningRecordErrorCode.ROUTE_POLYLINE_REQUIRED);
    }
}
