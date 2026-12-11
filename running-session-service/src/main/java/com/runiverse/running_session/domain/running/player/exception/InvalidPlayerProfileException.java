package com.runiverse.running_session.domain.running.player.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningPlayerErrorCode;

public class InvalidPlayerProfileException extends BusinessException {

    public InvalidPlayerProfileException() {
        super(RunningPlayerErrorCode.INVALID_PLAYER_PROFILE);
    }
}
