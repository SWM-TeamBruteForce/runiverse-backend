package com.runiverse.running_session.application.common.exception;

// 애플리케이션 오류 코드 — 메인과 같은 모양이다. 도메인마다 enum 하나씩, 생기는 대로 permits에 더한다
public sealed interface ErrorCode permits RunningErrorCode {

    String getCode();

    String getMessage();
}
