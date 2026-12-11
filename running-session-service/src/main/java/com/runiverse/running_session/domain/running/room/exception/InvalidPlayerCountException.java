package com.runiverse.running_session.domain.running.room.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRoomErrorCode;

public class InvalidPlayerCountException extends BusinessException {

    public InvalidPlayerCountException() {
        super(RunningRoomErrorCode.INVALID_PLAYER_COUNT);
    }
}
