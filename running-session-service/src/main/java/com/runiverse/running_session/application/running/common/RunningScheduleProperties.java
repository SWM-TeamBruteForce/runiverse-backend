package com.runiverse.running_session.application.running.common;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 방 확정 때 거는 예약의 시각 — 시작 · 강제 종료 시각은 방 확정이 싣고, 시작 통지 오프셋만 세션 설정이다.
// 메인 match.ready-offset과 같은 값이어야 한다 — 다르면 옛 엔진과 새 엔진의 시작 통지 시각이 갈린다
@ConfigurationProperties(prefix = "running")
@Validated
public record RunningScheduleProperties(
        // 시작 통지 = start_at - 이 값. 클라가 타이머를 걸 여유만 주면 된다
        @NotNull Duration readyOffset
) {
}
