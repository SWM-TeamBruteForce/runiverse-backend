package com.runiverse.running_session.presentation.running.websocket;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 한 소켓으로 보내기의 한도 — 메인과 같은 값이다. 넘기면 소켓을 닫아 앱이 다시 붙게 한다
@ConfigurationProperties(prefix = "running-websocket")
@Validated
public record RunningWebSocketProperties(
        @NotNull Duration sendTimeLimit,
        @NotNull DataSize sendBufferSizeLimit
) {
}
