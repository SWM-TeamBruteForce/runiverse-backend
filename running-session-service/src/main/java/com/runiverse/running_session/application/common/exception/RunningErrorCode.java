package com.runiverse.running_session.application.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

// 코드 · 문구는 메인과 같다 — 앱은 어느 서버가 답했는지 모른다(api-spec 5-D)
@Getter
@RequiredArgsConstructor
public enum RunningErrorCode implements ErrorCode {
    NOT_ROOM_PLAYER("NOT_ROOM_PLAYER", "이 방의 참가자가 아닙니다."),
    INVALID_ROOM_STATE("INVALID_ROOM_STATE", "지금은 시작할 수 없는 방입니다."),
    // 방 확정이 아직 닿지 않은 방(D-98) · 저장소 장애 — 클라는 잠시 뒤 RUNNING_START를 다시 보낸다
    RUNNING_SESSION_UNAVAILABLE("RUNNING_SESSION_UNAVAILABLE", "일시적인 오류로 러닝을 시작하지 못했습니다."),
    // 좌표를 저장하지 못한 경우 — 러닝은 계속된다. 클라는 로컬 트랙을 지우지 않고 재연결로 복구한다
    RUNNING_TRACK_UNAVAILABLE("RUNNING_TRACK_UNAVAILABLE", "위치 정보를 저장하지 못했습니다."),
    // 클라 로컬 트랙이 깨졌다 — 같은 배치를 다시 보내도 계속 거부된다
    PAUSE_SEGMENT_DECREASED("PAUSE_SEGMENT_DECREASED", "일시정지 구간 번호가 줄어들 수 없습니다."),
    // 이미 뛰기 시작했다 — 나가기 대신 RUNNING_FINISH(forced=true)로 그만둔다(D-123)
    RUNNING_LEAVE_UNAVAILABLE("RUNNING_LEAVE_UNAVAILABLE", "러닝 중에는 나갈 수 없습니다. 러닝을 종료해 주세요.");

    private final String code;
    private final String message;
}
