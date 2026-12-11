package com.runiverse.running_session.presentation.common.security;

import com.runiverse.running_session.domain.common.vo.UserId;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.Map;
import java.util.UUID;

// 토큰 검증은 보안 필터가 이미 했다 — 여기서는 검증된 subject를 연결에 새겨 둔다.
// 최소 버전 · 폐기 토큰은 보지 않는다(D-117)
public class JwtHandshakeInterceptor implements HandshakeInterceptor {

    public static final String USER_ID = "userId";

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        // 필터가 막으므로 보통 오지 않는다 — 경로 설정이 바뀌어 인증 없이 닿으면 여기서 막는다
        if (!(SecurityContextHolder.getContext().getAuthentication()
                instanceof JwtAuthenticationToken authentication)) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(USER_ID, new UserId(UUID.fromString(authentication.getToken().getSubject())));
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
    }
}
