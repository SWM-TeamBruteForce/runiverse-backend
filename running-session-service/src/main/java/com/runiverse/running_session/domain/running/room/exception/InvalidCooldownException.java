package com.runiverse.running_session.domain.running.room.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRoomErrorCode;

public class InvalidCooldownException extends BusinessException {

    public InvalidCooldownException() {
        super(RunningRoomErrorCode.INVALID_COOLDOWN);
    }
}
