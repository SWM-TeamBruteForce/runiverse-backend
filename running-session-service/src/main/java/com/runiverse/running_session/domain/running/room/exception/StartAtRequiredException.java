package com.runiverse.running_session.domain.running.room.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRoomErrorCode;

public class StartAtRequiredException extends BusinessException {

    public StartAtRequiredException() {
        super(RunningRoomErrorCode.START_AT_REQUIRED);
    }
}
