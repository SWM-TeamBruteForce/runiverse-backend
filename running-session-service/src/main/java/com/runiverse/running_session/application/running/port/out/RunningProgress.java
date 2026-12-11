package com.runiverse.running_session.application.running.port.out;

import java.util.UUID;

// 방에 퍼뜨리는 참가자 하나의 진행 — 메인과 같은 모양이다
public record RunningProgress(
        UUID userId,
        int distanceMeters,
        // 목표 없는 솔로 방은 target_distance가 null이다
        Integer targetDistanceMeters,
        // 마지막 좌표의 값을 그대로 옮긴다 — 단말이 못 재면 null
        Integer currentPaceSecondsPerKm,
        // 멈춘 것 · 끊긴 것 · 끝난 것을 느려진 것과 구분한다
        LiveRunningStatus status
) {
}
