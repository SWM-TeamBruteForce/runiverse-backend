package com.runiverse.running_session.unit_test.presentation.common;

import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.presentation.common.security.JwtHandshakeInterceptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.socket.WebSocketHandler;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("WS 핸드셰이크 인터셉터 단위 테스트")
class JwtHandshakeInterceptorTest {

    private static final UUID USER_ID = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");

    private final JwtHandshakeInterceptor interceptor = new JwtHandshakeInterceptor();
    private final ServerHttpRequest request = mock(ServerHttpRequest.class);
    private final ServerHttpResponse response = mock(ServerHttpResponse.class);
    private final WebSocketHandler handler = mock(WebSocketHandler.class);

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("검증된 토큰이면 subject를 userId로 연결에 새기고 통과시킨다")
    void putsUserId() {
        // given
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .subject(USER_ID.toString())
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        Map<String, Object> attributes = new HashMap<>();

        // when
        boolean accepted = interceptor.beforeHandshake(request, response, handler, attributes);

        // then
        assertThat(accepted).isTrue();
        assertThat(attributes.get(JwtHandshakeInterceptor.USER_ID)).isEqualTo(new UserId(USER_ID));
    }

    @Test
    @DisplayName("인증이 없으면 401로 막는다")
    void rejectsWithoutAuthentication() {
        // given
        Map<String, Object> attributes = new HashMap<>();

        // when
        boolean accepted = interceptor.beforeHandshake(request, response, handler, attributes);

        // then
        assertThat(accepted).isFalse();
        assertThat(attributes).isEmpty();
        verify(response).setStatusCode(HttpStatus.UNAUTHORIZED);
    }
}
