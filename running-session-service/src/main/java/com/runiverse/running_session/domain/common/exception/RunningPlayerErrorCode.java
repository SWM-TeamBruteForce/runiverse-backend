package com.runiverse.running_session.domain.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// 메인 RunningPlayerErrorCode에서 세션이 쓰는 코드를 옮기고(코드 · 메시지는 메인과 같다), 프로필 사본 · 몸무게 코드를 더했다
@Getter
@RequiredArgsConstructor
public enum RunningPlayerErrorCode implements ErrorCode {
    INVALID_RUNNING_PLAYER_ID("INVALID_RUNNING_PLAYER_ID", "러닝 참가자 ID가 올바르지 않습니다."),
    INVALID_PLAYER_STATUS_TRANSITION("INVALID_PLAYER_STATUS_TRANSITION", "허용되지 않는 참가자 상태 변경입니다."),
    INVALID_PLAYER_WEIGHT("INVALID_PLAYER_WEIGHT", "참가자 몸무게가 올바르지 않습니다."),
    INVALID_PLAYER_PROFILE("INVALID_PLAYER_PROFILE", "참가자 프로필 사본이 올바르지 않습니다.");
    private final String code;
    private final String message;
}
