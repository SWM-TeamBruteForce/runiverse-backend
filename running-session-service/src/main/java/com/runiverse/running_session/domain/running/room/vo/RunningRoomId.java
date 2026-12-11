package com.runiverse.running_session.domain.running.room.vo;

import com.runiverse.running_session.domain.running.room.exception.InvalidRunningRoomIdException;

// 메인이 매긴 방 번호 — 세션은 새로 매기지 않는다(D-27)
public record RunningRoomId(Long value) {

    public RunningRoomId {
        if (value == null || value < 1) {
            throw new InvalidRunningRoomIdException();
        }
    }
}
