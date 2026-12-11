package com.runiverse.running_session.domain.running.metric.vo;

import com.runiverse.running_session.domain.running.metric.exception.DistanceOutOfRangeException;

// 거리(미터) — 메인과 같은 범위다
public record Distance(int meters) {

    private static final int MIN = 1;
    private static final int MAX = 500_000; // 500km까지 제한인데 나중에 풀수도 있다.

    public Distance {
        if (meters < MIN || meters > MAX) {
            throw new DistanceOutOfRangeException();
        }
    }
}
