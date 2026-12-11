package com.runiverse.running_service.application.user.exception;

import com.runiverse.running_service.application.common.exception.BusinessException;
import com.runiverse.running_service.application.common.exception.UserErrorCode;

public class AccountDeletionInProgressException extends BusinessException {

    public AccountDeletionInProgressException() {
        super(UserErrorCode.ACCOUNT_DELETION_IN_PROGRESS);
    }
}
