package com.runiverse.running_session.application.common.exception;

import lombok.Getter;

// 유스케이스가 거절한 요청 — 코드가 그대로 클라이언트에 나간다(WS ERROR)
@Getter
public abstract class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    protected BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }
}
