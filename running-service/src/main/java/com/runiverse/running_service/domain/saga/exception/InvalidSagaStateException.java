package com.runiverse.running_service.domain.saga.exception;

import com.runiverse.running_service.domain.common.exception.BusinessException;
import com.runiverse.running_service.domain.common.exception.SagaInstanceErrorCode;

public class InvalidSagaStateException extends BusinessException {

    public InvalidSagaStateException() {
        super(SagaInstanceErrorCode.INVALID_SAGA_STATE);
    }
}
