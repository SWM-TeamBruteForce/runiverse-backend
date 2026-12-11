package com.runiverse.running_session.presentation.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// 토큰 검사 실패 코드 — 코드 문자열 · 메시지는 메인(running-service)과 같아야 앱이 같게 처리한다.
// TOKEN_BLOCKED는 블랙리스트를 보게 되면(M3 전에 정한다), ACCESS_DENIED는 권한 규칙이 생기면 더한다
@Getter
@RequiredArgsConstructor
public enum SecurityErrorCode {
    AUTHENTICATION_REQUIRED("AUTHENTICATION_REQUIRED", "인증이 필요합니다."),
    TOKEN_EXPIRED("TOKEN_EXPIRED", "액세스 토큰이 만료되었습니다."),
    INVALID_TOKEN("INVALID_TOKEN", "유효하지 않은 토큰입니다.");
    private final String code;
    private final String message;
}
