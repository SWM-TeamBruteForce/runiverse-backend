package com.runiverse.running_session.presentation.running.websocket.message;

public record RunningLeaveRequest(Long runningRoomId) {

    public boolean isValid() {
        return runningRoomId != null && runningRoomId > 0;
    }
}
