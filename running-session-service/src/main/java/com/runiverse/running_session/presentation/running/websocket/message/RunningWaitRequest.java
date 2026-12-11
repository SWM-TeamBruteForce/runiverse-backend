package com.runiverse.running_session.presentation.running.websocket.message;

// 확정 뒤 대기 입장(D-119) — WS에는 @Valid 파이프라인이 없어 핸들러가 직접 검증한다
public record RunningWaitRequest(Long runningRoomId) {

    public boolean isValid() {
        return runningRoomId != null && runningRoomId > 0;
    }
}
