package com.runiverse.running_session.presentation.running.websocket.message;

import com.runiverse.running_session.application.common.exception.ErrorCode;

// WS 오류 변환기 — 세션 오류 코드를 api-spec의 코드 문자열 그대로 내보낸다(migration 「원격처럼」).
// sourceType은 오류를 일으킨 요청의 event다 — 봉투를 못 읽었으면 null
public record ErrorPayload(String code, String message, String sourceType) {

    // 봉투 단계 실패
    public static ErrorPayload of(RunningWebSocketErrorCode errorCode, String sourceType) {
        return new ErrorPayload(errorCode.getCode(), errorCode.getMessage(), sourceType);
    }

    // 유스케이스가 거절한 실패 — 코드 · 문구는 application ErrorCode가 정본이다
    public static ErrorPayload of(ErrorCode errorCode, String sourceType) {
        return new ErrorPayload(errorCode.getCode(), errorCode.getMessage(), sourceType);
    }
}
