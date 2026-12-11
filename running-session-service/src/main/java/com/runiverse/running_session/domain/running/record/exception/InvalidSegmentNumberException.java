package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class InvalidSegmentNumberException extends BusinessException {

    public InvalidSegmentNumberException() {
        super(RunningRecordErrorCode.INVALID_SEGMENT_NUMBER);
    }
}
