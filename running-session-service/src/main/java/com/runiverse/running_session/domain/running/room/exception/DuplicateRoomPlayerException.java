package com.runiverse.running_session.domain.running.room.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRoomErrorCode;

public class DuplicateRoomPlayerException extends BusinessException {

    public DuplicateRoomPlayerException() {
        super(RunningRoomErrorCode.DUPLICATE_ROOM_PLAYER);
    }
}
