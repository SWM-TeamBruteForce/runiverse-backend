package com.runiverse.running_session.domain.running.room.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningRoomErrorCode;

public class RoomPlayersRequiredException extends BusinessException {

    public RoomPlayersRequiredException() {
        super(RunningRoomErrorCode.ROOM_PLAYERS_REQUIRED);
    }
}
