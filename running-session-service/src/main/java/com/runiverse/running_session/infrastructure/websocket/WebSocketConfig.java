package com.runiverse.running_session.infrastructure.websocket;

import com.runiverse.running_session.presentation.common.security.JwtHandshakeInterceptor;
import com.runiverse.running_session.presentation.running.websocket.RunningWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {

    private final RunningWebSocketHandler runningWebSocketHandler;
    private final WebSocketProperties webSocketProperties;

    // Origin 검사는 기본값(같은 출처)이다 — 앱은 Origin을 보내지 않아 걸리지 않고, 브라우저는 부르지 않는다(SecurityConfig)
    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(runningWebSocketHandler, webSocketProperties.runningEndpoint())
                .addInterceptors(new JwtHandshakeInterceptor());
    }

    @Bean
    public ServletServerContainerFactoryBean webSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize((int) webSocketProperties.maxTextMessageBufferSize().toBytes());
        container.setMaxSessionIdleTimeout(webSocketProperties.idleTimeout().toMillis());
        return container;
    }
}
