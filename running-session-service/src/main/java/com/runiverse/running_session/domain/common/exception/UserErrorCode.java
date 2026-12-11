package com.runiverse.running_session.domain.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// 메인 UserErrorCode에서 세션이 쓰는 코드만 옮긴다 — 코드 · 메시지는 메인과 같다
@Getter
@RequiredArgsConstructor
public enum UserErrorCode implements ErrorCode {
    USER_ID_REQUIRED("USER_ID_REQUIRED", "사용자 ID는 필수입니다."),
    INVALID_USER_ID_FORMAT("INVALID_USER_ID_FORMAT", "사용자 ID는 UUIDv7 형식이어야 합니다.");
    private final String code;
    private final String message;
}
