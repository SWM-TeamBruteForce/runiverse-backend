package com.runiverse.running_session.infrastructure.security.jwt;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

// 세션은 검증만 한다 — 발급(유효 기간 · refresh 토큰)은 메인 몫이라 받지 않는다.
// 값은 메인과 같아야 메인이 발급한 토큰이 통과한다
@ConfigurationProperties(prefix = "jwt")
@Validated
public record JwtProperties(
        @NotBlank String issuer,
        @NotBlank String audience,
        @NotNull @Valid TokenSpec accessToken
) {

    public record TokenSpec(@NotBlank String secret) {

    }
}
