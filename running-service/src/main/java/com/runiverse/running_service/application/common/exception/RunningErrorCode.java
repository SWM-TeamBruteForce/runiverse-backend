package com.runiverse.running_service.application.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum RunningErrorCode implements ErrorCode {
    RUNNING_ALREADY_IN_PROGRESS("RUNNING_ALREADY_IN_PROGRESS", "이미 진행 중인 매칭이 있습니다."),
    // 러닝 결과 · 구간별 결과 조회가 REST 403으로 던진다
    NOT_ROOM_PLAYER("NOT_ROOM_PLAYER", "이 방의 참가자가 아닙니다."),
    // 세션이 보낸 결과를 메인 사본에 쓸 수 없다 — Kafka 결과 반영 전용이라 HTTP로 나가지 않는다.
    // 오류 처리기가 이 예외로 메시지를 보관 표에 남긴다(D-110 3 · D-112 6)
    RUNNING_RESULT_NOT_APPLICABLE("RUNNING_RESULT_NOT_APPLICABLE", "러닝 결과를 반영할 수 없습니다.");
    private final String code;
    private final String message;
}
