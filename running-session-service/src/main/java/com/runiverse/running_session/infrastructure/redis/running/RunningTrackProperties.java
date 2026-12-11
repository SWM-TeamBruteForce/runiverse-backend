package com.runiverse.running_session.infrastructure.redis.running;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 참가자 러닝 데이터(running-session:track:*)의 수명 — 정리되지 못한 키가 영구히 남지 않게 한다(메인과 같은 값)
@ConfigurationProperties(prefix = "running-track")
@Validated
public record RunningTrackProperties(@NotNull Duration ttl) {
}
