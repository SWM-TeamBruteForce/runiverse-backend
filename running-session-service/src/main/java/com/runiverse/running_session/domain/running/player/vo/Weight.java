package com.runiverse.running_session.domain.running.player.vo;

import com.runiverse.running_session.domain.running.player.exception.InvalidPlayerWeightException;

import java.math.BigDecimal;
import java.math.RoundingMode;

// 확정 때 몸무게(kg, 소수 한 자리) — 칼로리용 사본이다. 범위 규칙(20~300kg)은 메인 온보딩이 지키고,
// 세션은 받은 값을 다시 거르지 않는다 — 메인 규칙이 바뀌어 방 확정이 막히면 그 방이 세션에 없다.
// 칼럼(numeric(4,1))에 들어가는지만 본다
public record Weight(BigDecimal kg) {

    private static final BigDecimal MAX = new BigDecimal("999.9");

    public Weight {
        if (kg == null) {
            throw new InvalidPlayerWeightException();
        }
        kg = kg.setScale(1, RoundingMode.HALF_UP);
        if (kg.signum() <= 0 || kg.compareTo(MAX) > 0) {
            throw new InvalidPlayerWeightException();
        }
    }
}
