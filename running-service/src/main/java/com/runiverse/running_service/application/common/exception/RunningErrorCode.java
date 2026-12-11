package com.runiverse.running_service.application.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum RunningErrorCode implements ErrorCode {
    RUNNING_ALREADY_IN_PROGRESS("RUNNING_ALREADY_IN_PROGRESS", "이미 진행 중인 매칭이 있습니다."),
    // 아래 셋은 WS ERROR 메시지로 나간다(NOT_ROOM_PLAYER는 결과 조회 REST의 403에도 쓴다)
    ROOM_NOT_FOUND("ROOM_NOT_FOUND", "러닝 정보를 찾을 수 없습니다."),
    NOT_ROOM_PLAYER("NOT_ROOM_PLAYER", "이 방의 참가자가 아닙니다."),
    INVALID_ROOM_STATE("INVALID_ROOM_STATE", "지금은 시작할 수 없는 방입니다."),
    // 외부 저장소 장애로 세션을 등록하지 못한 경우 — 클라는 잠시 뒤 RUNNING_START를 재시도한다
    RUNNING_SESSION_UNAVAILABLE("RUNNING_SESSION_UNAVAILABLE", "일시적인 오류로 러닝을 시작하지 못했습니다."),
    // 좌표를 저장하지 못한 경우 — 러닝은 계속된다. 클라는 로컬 트랙을 지우지 않고 재연결로 복구한다
    RUNNING_TRACK_UNAVAILABLE("RUNNING_TRACK_UNAVAILABLE", "위치 정보를 저장하지 못했습니다."),
    // 클라 로컬 트랙이 깨졌다 — 같은 배치를 다시 보내도 계속 거부된다. WS ERROR로 나간다
    PAUSE_SEGMENT_DECREASED("PAUSE_SEGMENT_DECREASED", "일시정지 구간 번호가 줄어들 수 없습니다."),
    // 세션이 보낸 결과를 메인 사본에 쓸 수 없다 — Kafka 결과 반영 전용이라 HTTP로 나가지 않는다.
    // 오류 처리기가 이 예외로 메시지를 보관 표에 남긴다(D-110 3 · D-112 6)
    RUNNING_RESULT_NOT_APPLICABLE("RUNNING_RESULT_NOT_APPLICABLE", "러닝 결과를 반영할 수 없습니다.");
    private final String code;
    private final String message;
}
