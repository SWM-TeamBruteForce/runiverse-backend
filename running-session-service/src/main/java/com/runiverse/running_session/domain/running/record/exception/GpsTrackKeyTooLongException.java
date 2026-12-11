package com.runiverse.running_session.domain.running.record.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRecordErrorCode;

public class GpsTrackKeyTooLongException extends BusinessException {

    public GpsTrackKeyTooLongException() {
        super(RunningRecordErrorCode.GPS_TRACK_KEY_TOO_LONG);
    }
}
