package com.runiverse.running_session.domain.running.player.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.RunningPlayerErrorCode;

public class InvalidPlayerWeightException extends BusinessException {

    public InvalidPlayerWeightException() {
        super(RunningPlayerErrorCode.INVALID_PLAYER_WEIGHT);
    }
}
