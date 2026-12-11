package com.runiverse.running_service.domain.saga.exception;

import com.runiverse.running_service.domain.common.exception.BusinessException;
import com.runiverse.running_service.domain.common.exception.SagaInstanceErrorCode;

public class InvalidSagaTargetException extends BusinessException {

    public InvalidSagaTargetException() {
        super(SagaInstanceErrorCode.INVALID_SAGA_TARGET);
    }
}
