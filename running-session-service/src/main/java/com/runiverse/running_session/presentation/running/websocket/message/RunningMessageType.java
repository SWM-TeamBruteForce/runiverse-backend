package com.runiverse.running_session.presentation.running.websocket.message;

import com.runiverse.running_session.presentation.common.websocket.WebSocketEnvelope;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;

// api-spec 5의 메시지 타입
public enum RunningMessageType {
    // C -> S
    HEALTH_CHECK,
    // 확정 뒤 대기 입장 — 세션에만 있다(D-119). 옛 엔진은 UNSUPPORTED_MESSAGE_TYPE으로 답한다
    RUNNING_WAIT,
    RUNNING_START,
    RUNNING_LOCATION_UPDATE,
    RUNNING_PAUSE,
    RUNNING_RESUME,
    RUNNING_FINISH,
    // 확정 뒤 이탈 — 세션에만 있다(D-123). 시작하지 않은 참가만 나간다
    RUNNING_LEAVE,

    // S -> C
    HEALTH_CHECKED,
    RUNNING_WAITING,
    // 곧 시작 통지 — 대기 입장 연결이 받는다(D-122). 매칭 SSE의 RUNNING_READY와 같은 data다
    RUNNING_READY,
    RUNNING_STARTED,
    RUNNING_PROGRESS_UPDATED,
    RUNNING_COMBO_UPDATED,
    // 끝내기 ack — 끝난 참가자의 늦은 좌표 · 다시 보낸 끝내기에도 같은 값이 간다. 앱이 로컬 트랙을 지운다
    RUNNING_FINISHED,
    // 다 뛰었다고 보고 누른 끝내기(forced=false)의 확정 거리가 목표에 못 미쳤다 — ack가 아니다
    RUNNING_GOAL_PENDING,
    // 확정 뒤 이탈 ack — data는 비운다
    RUNNING_LEFT,
    // 대기 멤버 변화 — 누가 나갔다. data는 RUNNING_WAITING과 같은 모양이다(D-123)
    RUNNING_MEMBERS_UPDATED,
    ERROR;

    // 모르는 타입은 예외가 아니라 빈 값이다 — 연결을 끊지 않고 ERROR로 돌려주기 위해서다
    public static Optional<RunningMessageType> from(String raw) {
        return Arrays.stream(values())
                .filter(messageType -> messageType.name().equals(raw))
                .findFirst();
    }

    public WebSocketEnvelope message() {
        return new WebSocketEnvelope(name(), Map.of());
    }

    public WebSocketEnvelope message(Object data) {
        return new WebSocketEnvelope(name(), data);
    }
}
