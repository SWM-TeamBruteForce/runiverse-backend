package com.runiverse.running_session.domain.running.room.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRoomErrorCode;

public class UnsupportedRunningRoomTypeException extends BusinessException {

    public UnsupportedRunningRoomTypeException() {
        super(RunningRoomErrorCode.UNSUPPORTED_ROOM_TYPE);
    }
}
