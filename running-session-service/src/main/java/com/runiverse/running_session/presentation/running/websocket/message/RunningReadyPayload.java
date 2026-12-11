package com.runiverse.running_session.presentation.running.websocket.message;

import com.runiverse.running_session.application.running.port.out.RunningReadyNotice;

import java.time.LocalDateTime;

// RUNNING_READY의 data(api-spec 5-C, D-122) — 매칭 SSE의 같은 이름 이벤트와 같은 모양이다
public record RunningReadyPayload(Long runningRoomId, LocalDateTime scheduledStartAt, long startsInMs) {

    public static RunningReadyPayload from(RunningReadyNotice notice) {
        return new RunningReadyPayload(notice.runningRoomId(), notice.scheduledStartAt(), notice.startsInMs());
    }
}
