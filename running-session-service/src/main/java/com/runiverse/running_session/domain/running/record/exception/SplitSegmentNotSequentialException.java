package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class SplitSegmentNotSequentialException extends BusinessException {

    public SplitSegmentNotSequentialException() {
        super(RunningRecordErrorCode.SPLIT_SEGMENT_NOT_SEQUENTIAL);
    }
}
