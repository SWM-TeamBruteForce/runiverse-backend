package com.runiverse.running_service.domain.saga.exception;

import com.runiverse.running_service.domain.common.exception.BusinessException;
import com.runiverse.running_service.domain.common.exception.SagaInstanceErrorCode;

public class SagaIdRequiredException extends BusinessException {

    public SagaIdRequiredException() {
        super(SagaInstanceErrorCode.SAGA_ID_REQUIRED);
    }
}
