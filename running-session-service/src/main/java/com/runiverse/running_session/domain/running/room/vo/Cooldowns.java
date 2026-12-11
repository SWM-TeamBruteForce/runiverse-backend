package com.runiverse.running_session.domain.running.room.vo;

import com.runiverse.running_session.domain.running.room.exception.InvalidCooldownException;

// 페널티 쿨다운 길이(초) — 메인 설정값을 방 확정이 실어 온다(14-1). 세션은 끝낼 때 이 길이로 cooldown_until을 계산한다
public record Cooldowns(int leaveSeconds, int earlyFinishSeconds) {

    public Cooldowns {
        if (leaveSeconds < 0 || earlyFinishSeconds < 0) {
            throw new InvalidCooldownException();
        }
    }
}
