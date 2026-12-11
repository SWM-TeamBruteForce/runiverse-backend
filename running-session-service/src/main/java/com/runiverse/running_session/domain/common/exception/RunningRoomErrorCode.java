package com.runiverse.running_session.domain.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// 메인 RunningRoomErrorCode에서 세션이 쓰는 코드를 옮기고(코드 · 메시지는 메인과 같다), 방 확정 검사 코드를 더했다
@Getter
@RequiredArgsConstructor
public enum RunningRoomErrorCode implements ErrorCode {
    INVALID_RUNNING_ROOM_ID("INVALID_RUNNING_ROOM_ID", "러닝방 ID가 올바르지 않습니다."),
    ROOM_TYPE_REQUIRED("ROOM_TYPE_REQUIRED", "러닝방 종류는 필수입니다."),
    UNSUPPORTED_ROOM_TYPE("UNSUPPORTED_ROOM_TYPE", "지원하지 않는 러닝방 종류입니다."),
    INVALID_ROOM_STATUS_TRANSITION("INVALID_ROOM_STATUS_TRANSITION", "허용되지 않는 러닝방 상태 변경입니다."),
    INVALID_PLAYER_COUNT("INVALID_PLAYER_COUNT", "방 인원 구성이 올바르지 않습니다."),
    START_AT_REQUIRED("START_AT_REQUIRED", "시작 시각은 필수입니다."),
    INVALID_CLOSE_AT("INVALID_CLOSE_AT", "방 상태와 닫힌 시각이 일치하지 않습니다."),
    NOT_ROOM_PLAYER("NOT_ROOM_PLAYER", "이 방의 참가자가 아닙니다."),
    ROOM_PLAYERS_REQUIRED("ROOM_PLAYERS_REQUIRED", "확정된 방에는 참가자가 한 명 이상 있어야 합니다."),
    DUPLICATE_ROOM_PLAYER("DUPLICATE_ROOM_PLAYER", "같은 사용자나 참가 번호가 방에 두 번 들어 있습니다."),
    INVALID_ROOM_SCHEDULE("INVALID_ROOM_SCHEDULE", "방 종류와 모집 마감 · 강제 종료 시각이 맞지 않습니다."),
    INVALID_COOLDOWN("INVALID_COOLDOWN", "쿨다운 길이는 0초 이상이어야 합니다.");
    private final String code;
    private final String message;
}
