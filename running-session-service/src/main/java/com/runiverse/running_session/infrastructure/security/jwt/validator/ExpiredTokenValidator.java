package com.runiverse.running_session.infrastructure.security.jwt.validator;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Duration;
import java.time.Instant;

// 만료를 따로 본다 — 진입점이 이 코드로 '만료'(TOKEN_EXPIRED)와 '잘못된 토큰'을 가른다.
// 메인(running-service)과 같은 코드 · 같은 허용 오차여야 두 서버가 같은 토큰을 같게 판정한다
public class ExpiredTokenValidator implements OAuth2TokenValidator<Jwt> {

    public static final String ERROR_CODE = "token_expired";
    private static final Duration CLOCK_SKEW = Duration.ofSeconds(60);

    @Override
    public OAuth2TokenValidatorResult validate(Jwt jwt) {
        Instant expiresAt = jwt.getExpiresAt();
        if (expiresAt != null && Instant.now().minus(CLOCK_SKEW).isAfter(expiresAt)) {
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error(ERROR_CODE, "액세스 토큰이 만료되었습니다", null)
            );
        }
        return OAuth2TokenValidatorResult.success();
    }
}
