package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class InvalidSplitNumberException extends BusinessException {

    public InvalidSplitNumberException() {
        super(RunningRecordErrorCode.INVALID_SPLIT_NUMBER);
    }
}
