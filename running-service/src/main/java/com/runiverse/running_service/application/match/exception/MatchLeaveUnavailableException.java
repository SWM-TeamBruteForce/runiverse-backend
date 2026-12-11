package com.runiverse.running_service.application.match.exception;

import com.runiverse.running_service.application.common.exception.BusinessException;
import com.runiverse.running_service.application.common.exception.MatchErrorCode;

public class MatchLeaveUnavailableException extends BusinessException {

    public MatchLeaveUnavailableException() {
        super(MatchErrorCode.MATCH_LEAVE_UNAVAILABLE);
    }
}
