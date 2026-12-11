package com.runiverse.running_service.domain.saga.vo;

import com.runiverse.running_service.domain.saga.exception.InvalidSagaRetryBackoffException;

import java.time.Duration;

// 다시 보내기 간격(D-89) — n번째로 쓴 요청 뒤에는 base × 2^(n-1)을 기다리고, max를 넘지 않는다.
// 탈퇴는 1분 · 30분이라 1 · 2 · 4 · 8 · 16분, 그 뒤 30분마다다
public record SagaRetryBackoff(Duration base, Duration max) {

    public SagaRetryBackoff {
        if (base == null || max == null || base.isNegative() || base.isZero() || max.compareTo(base) < 0) {
            throw new InvalidSagaRetryBackoffException();
        }
    }

    // attempts — 지금까지 요청을 쓴 횟수(처음 한 번 포함). 두 배씩 늘리다 max에서 멈춰 넘침이 없다
    public Duration delayAfter(int attempts) {
        Duration delay = base;
        for (int sent = 1; sent < attempts && delay.compareTo(max) < 0; sent++) {
            delay = delay.multipliedBy(2);
        }
        return delay.compareTo(max) > 0 ? max : delay;
    }
}
