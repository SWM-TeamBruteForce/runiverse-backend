package com.runiverse.running_session.infrastructure.websocket;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 유휴 시간은 연결 시간 제한 사슬의 서버 고리다(runtime 「연결 시간 제한 사슬」) — 메인과 같은 값
@ConfigurationProperties(prefix = "websocket")
@Validated
public record WebSocketProperties(
        @NotNull Duration idleTimeout,
        @NotNull DataSize maxTextMessageBufferSize,
        @NotBlank String runningEndpoint
) {
}
