package com.runiverse.running_session.domain.running.room.vo;

import com.runiverse.running_session.domain.running.room.exception.InvalidPlayerCountException;

// 방 인원 — 메인과 같은 범위다. 확정 뒤에는 늘지 않고 확정 뒤 이탈로만 준다
public record PlayerCount(int current, int max) {

    // 현재 서비스 최대 정원
    public static final int MAX_PLAYER = 4;

    public PlayerCount {
        if (max < 1 || current < 0 || current > max || max > MAX_PLAYER) {
            throw new InvalidPlayerCountException();
        }
    }

    // 확정 뒤 이탈 — 한 명 줄인 값을 돌려준다. 0명 아래로는 내려가지 않는다(생성자가 막는다)
    public PlayerCount leave() {
        return new PlayerCount(current - 1, max);
    }
}
