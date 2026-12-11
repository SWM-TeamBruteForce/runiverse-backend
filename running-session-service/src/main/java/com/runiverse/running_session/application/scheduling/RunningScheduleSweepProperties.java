package com.runiverse.running_session.application.scheduling;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 밀린 예약 훑기(OverdueJobSweeper) — 주기 · 유예 · 한 번에 다시 돌릴 수
@ConfigurationProperties(prefix = "running-schedule")
@Validated
public record RunningScheduleSweepProperties(
        // 몇 초마다 훑는가 — @Scheduled가 같은 키를 읽는다
        @NotNull Duration sweepInterval,
        // 시각이 이만큼 지난 것만 다시 돌린다 — 제때 깬 타이머가 실행 중인 행과 겹쳐 잠금을 기다리지 않게
        @NotNull Duration sweepGrace,
        // 한 번에 다시 돌릴 최대 수 — 오래 내려가 있다 켜졌을 때 한 주기가 길어지지 않게. 남은 것은 다음 주기가 한다
        @Positive int sweepBatchSize
) {
}
