package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class SegmentNumberNotSequentialException extends BusinessException {

    public SegmentNumberNotSequentialException() {
        super(RunningRecordErrorCode.SEGMENT_NUMBER_NOT_SEQUENTIAL);
    }
}
