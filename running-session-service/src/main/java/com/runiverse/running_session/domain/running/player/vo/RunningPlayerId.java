package com.runiverse.running_session.domain.running.player.vo;

import com.runiverse.running_session.domain.running.player.exception.InvalidRunningPlayerIdException;

// 메인이 매긴 참가 신청 번호 — 세션은 새로 매기지 않는다(D-27)
public record RunningPlayerId(Long value) {

    public RunningPlayerId {
        if (value == null || value < 1) {
            throw new InvalidRunningPlayerIdException();
        }
    }
}
