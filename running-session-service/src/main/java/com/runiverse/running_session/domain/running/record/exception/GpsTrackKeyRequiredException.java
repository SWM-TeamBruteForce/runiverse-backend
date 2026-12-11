package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class GpsTrackKeyRequiredException extends BusinessException {

    public GpsTrackKeyRequiredException() {
        super(RunningRecordErrorCode.GPS_TRACK_KEY_REQUIRED);
    }
}
