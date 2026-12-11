package com.runiverse.running_session.application.running.common;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;


@ConfigurationProperties(prefix = "running-finish")
@Validated
public record RunningFinishProperties(
        // 확정 거리 ÷ 목표 거리가 이 값 미만이면 RUNNING_LEFT_PENALTY
        @NotNull @DecimalMin("0.0") @DecimalMax("1.0") Double penaltyDistanceRatio,
        @NotNull @Positive Integer splitDistanceMeters,
        // 둘 중 하나라도 못 넘기면 기록 없이 상태만 확정한다
        @NotNull @Positive Integer minDistanceMeters,
        @NotNull @Positive Integer minDurationSeconds,
        // 이 값 이하의 고도 변화는 GPS 수직 오차로 보고 버린다
        @NotNull @Positive Double elevationNoiseThresholdMeters
        // 조기 종료 제재 기간은 두지 않는다 — 방 확정이 실어 온 방의 값으로 cooldownUntil을 계산한다(Cooldowns)
) {

}
