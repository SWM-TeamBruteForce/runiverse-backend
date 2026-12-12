package com.runiverse.running_service.application.running.common;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

@ConfigurationProperties(prefix = "running-finish")
@Validated
public record RunningFinishProperties(
        @NotNull @Positive Integer splitDistanceMeters,
        // 조기 종료 제재로 매칭 신청이 막히는 기간 — 취소 이탈(match.cooldown)과 따로 둔다
        @NotNull Duration cooldown
) {

}
