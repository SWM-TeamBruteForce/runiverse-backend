package com.runiverse.running_session.domain.common.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.UserErrorCode;

public class InvalidUserIdFormatException extends BusinessException {

    public InvalidUserIdFormatException() {
        super(UserErrorCode.INVALID_USER_ID_FORMAT);
    }
}
