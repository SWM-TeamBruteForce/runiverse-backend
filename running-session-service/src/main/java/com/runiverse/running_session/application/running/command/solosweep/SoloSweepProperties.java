package com.runiverse.running_session.application.running.command.solosweep;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 혼자 달리기 청소기(SoloRunningSweeper) — 주기 · 기준 · 한 번에 볼 방 수(D-122)
@ConfigurationProperties(prefix = "running-solo-sweep")
@Validated
public record SoloSweepProperties(
        // 몇 분마다 훑는가 — @Scheduled가 같은 키를 읽는다
        @NotNull Duration interval,
        // 시작 뒤 이만큼 지나도 닫히지 않은 방을 닫는다 — 매칭 방 강제 종료(시작 + 6시간)와 같다
        @NotNull Duration offset,
        // 한 번에 볼 최대 방 수 — 남은 방은 다음 주기가 본다
        @Positive int batchSize
) {
}
