package com.runiverse.running_session.domain.running.room.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRoomErrorCode;

public class InvalidRoomScheduleException extends BusinessException {

    public InvalidRoomScheduleException() {
        super(RunningRoomErrorCode.INVALID_ROOM_SCHEDULE);
    }
}
