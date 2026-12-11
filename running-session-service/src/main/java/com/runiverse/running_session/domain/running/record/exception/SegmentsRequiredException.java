package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class SegmentsRequiredException extends BusinessException {

    public SegmentsRequiredException() {
        super(RunningRecordErrorCode.SEGMENTS_REQUIRED);
    }
}
