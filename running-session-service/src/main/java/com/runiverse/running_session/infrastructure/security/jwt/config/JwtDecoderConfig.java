package com.runiverse.running_session.infrastructure.security.jwt.config;

import com.runiverse.running_session.infrastructure.security.jwt.JwtProperties;
import com.runiverse.running_session.infrastructure.security.jwt.key.JwtSecretKeyFactory;
import com.runiverse.running_session.infrastructure.security.jwt.validator.AudienceValidator;
import com.runiverse.running_session.infrastructure.security.jwt.validator.ExpiredTokenValidator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

// 메인이 발급한 access 토큰을 검증만 한다 — HS256 임시안(D-30, D-95: ES256은 M7 전).
// 메인과 달리 폐기 토큰(블랙리스트)은 보지 않는다 — 서비스마다 Redis가 하나라 바로 못 읽는다(D-49).
// 어떻게 알지는 M3 전에 정한다(architecture 「정하지 않은 것」 5) — 그때까지 로그아웃한 토큰도 만료 전까지 통한다
@Configuration
public class JwtDecoderConfig {

    @Bean
    public JwtDecoder accessTokenDecoder(JwtProperties properties) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder
                .withSecretKey(JwtSecretKeyFactory.create(properties.accessToken().secret()))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithValidators(
                new JwtIssuerValidator(properties.issuer()), // ISSUER 체크
                new AudienceValidator(properties.audience()), // AUDIENCE 체크
                new ExpiredTokenValidator() // 만료 토큰 체크
        ));
        return decoder;
    }
}
