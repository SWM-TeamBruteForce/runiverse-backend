package com.runiverse.running_service.domain.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum SagaInstanceErrorCode implements ErrorCode {
    SAGA_ID_REQUIRED("SAGA_ID_REQUIRED", "saga ID는 필수입니다."),
    INVALID_SAGA_TARGET("INVALID_SAGA_TARGET", "saga의 종류와 대상이 올바르지 않습니다."),
    INVALID_SAGA_STATE("INVALID_SAGA_STATE", "saga 상태와 다시 보낼 시각이 일치하지 않습니다."),
    INVALID_SAGA_ATTEMPTS("INVALID_SAGA_ATTEMPTS", "saga 시도 횟수가 올바르지 않습니다."),
    INVALID_SAGA_RETRY_BACKOFF("INVALID_SAGA_RETRY_BACKOFF", "saga 다시 보내기 간격이 올바르지 않습니다.");
    private final String code;
    private final String message;
}
