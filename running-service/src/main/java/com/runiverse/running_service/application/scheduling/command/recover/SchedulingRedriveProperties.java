package com.runiverse.running_service.application.scheduling.command.recover;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 밀린 예약 다시 돌리기(D-99 · D-128) — 주기 작업이 도는 간격은 스케줄러가 따로 읽는다(interval)
@ConfigurationProperties(prefix = "scheduling.redrive")
@Validated
public record SchedulingRedriveProperties(
        // 시각이 이만큼 지나도 실행되지 않은 예약을 밀린 것으로 본다 — 제때 깬 타이머와 겹치지 않게 둔다
        @NotNull Duration grace,
        // 다시 돌려 이만큼 실패하면 멈추고 알람을 낸다
        @Positive int maxFailures
) {
}
