package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class SplitRouteNotConnectedException extends BusinessException {

    public SplitRouteNotConnectedException() {
        super(RunningRecordErrorCode.SPLIT_ROUTE_NOT_CONNECTED);
    }
}
