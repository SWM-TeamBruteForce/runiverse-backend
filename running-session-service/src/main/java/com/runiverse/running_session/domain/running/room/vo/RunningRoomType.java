package com.runiverse.running_session.domain.running.room.vo;

import com.runiverse.running_session.domain.running.room.exception.RunningRoomTypeRequiredException;
import com.runiverse.running_session.domain.running.room.exception.UnsupportedRunningRoomTypeException;

import java.util.Locale;

// 메인과 같은 세 종류다. 방을 만드는 규칙(initialStatus · isMatchable)은 메인 것이라 옮기지 않는다 —
// 세션 방은 확정된 채로만 들어온다(14-1)
public enum RunningRoomType {
    SOLO, // 혼자 러닝
    MATCH, // 매칭 러닝
    INVITE; // 초대 러닝

    // 문자열 → 종류. 받은 이벤트의 오타가 조용히 다른 종류로 저장되지 않게 막는다
    public static RunningRoomType from(String value) {
        if (value == null) {
            throw new RunningRoomTypeRequiredException();
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            throw new RunningRoomTypeRequiredException();
        }
        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new UnsupportedRunningRoomTypeException();
        }
    }
}
