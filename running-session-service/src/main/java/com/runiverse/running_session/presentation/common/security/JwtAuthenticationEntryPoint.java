package com.runiverse.running_session.presentation.common.security;

import com.runiverse.running_session.infrastructure.security.jwt.validator.ExpiredTokenValidator;
import com.runiverse.running_session.presentation.common.exception.SecurityErrorCode;
import com.runiverse.running_session.presentation.common.response.ErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

// 토큰 검사에 실패하면 메인(running-service)과 같은 모양으로 401을 쓴다 — 앱은 code로 재발급과 다시 로그인을 가른다.
// 보안 코드는 모두 그대로 노출한다(메인의 노출 정책에서도 전부 노출이다)
@Slf4j
@Component
@RequiredArgsConstructor
public class JwtAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ObjectMapper objectMapper;

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException authException
    ) throws IOException {
        SecurityErrorCode errorCode = resolve(authException);
        log.warn("인증 실패: {} - {}", errorCode.getCode(), errorCode.getMessage());
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getWriter(),
                new ErrorResponse(errorCode.getCode(), errorCode.getMessage()));
    }

    private SecurityErrorCode resolve(AuthenticationException authException) {
        // 만료는 validator가 심어둔 코드로 판별한다
        if (authException.getCause() instanceof JwtValidationException validationException) {
            boolean expired = validationException.getErrors().stream()
                    .anyMatch(error -> ExpiredTokenValidator.ERROR_CODE.equals(error.getErrorCode()));
            if (expired) {
                return SecurityErrorCode.TOKEN_EXPIRED;
            }
        }
        // 토큰을 아예 보내지 않은 경우
        if (authException instanceof InsufficientAuthenticationException) {
            return SecurityErrorCode.AUTHENTICATION_REQUIRED;
        }
        return SecurityErrorCode.INVALID_TOKEN;
    }
}
