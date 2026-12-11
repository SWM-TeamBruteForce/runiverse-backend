package com.runiverse.running_session.application.running.command.reconcile;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 러닝 DB ↔ 메인 사본 대조 창(D-131) — 메인 · 세션이 같은 값을 써야 견줄 수 있다. 주기는 스케줄러가 따로 읽는다(interval)
@ConfigurationProperties(prefix = "reconcile")
@Validated
public record ReconcileProperties(
        // 지금부터 이만큼 전까지 끝난 것을 센다
        @NotNull Duration window,
        // 막 끝난 것은 반영 중이라 이만큼은 빼고 센다
        @NotNull Duration grace
) {
}
