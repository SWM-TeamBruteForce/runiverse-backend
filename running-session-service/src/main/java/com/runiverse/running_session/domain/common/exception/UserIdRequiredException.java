package com.runiverse.running_session.domain.common.exception;

import com.runiverse.running_session.domain.common.exception.BusinessException;
import com.runiverse.running_session.domain.common.exception.UserErrorCode;

public class UserIdRequiredException extends BusinessException {

    public UserIdRequiredException() {
        super(UserErrorCode.USER_ID_REQUIRED);
    }
}
