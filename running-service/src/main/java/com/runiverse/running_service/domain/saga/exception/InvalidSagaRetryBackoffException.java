package com.runiverse.running_service.domain.saga.exception;

import com.runiverse.running_service.domain.common.exception.BusinessException;
import com.runiverse.running_service.domain.common.exception.SagaInstanceErrorCode;

public class InvalidSagaRetryBackoffException extends BusinessException {

    public InvalidSagaRetryBackoffException() {
        super(SagaInstanceErrorCode.INVALID_SAGA_RETRY_BACKOFF);
    }
}
