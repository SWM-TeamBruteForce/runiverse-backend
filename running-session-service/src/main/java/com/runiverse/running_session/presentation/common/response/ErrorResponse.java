package com.runiverse.running_session.presentation.common.response;

// 메인(running-service)과 같은 에러 응답 모양이다 — 앱이 두 서버의 응답을 같게 읽는다
public record ErrorResponse(
        String code,
        String message
) {

}
