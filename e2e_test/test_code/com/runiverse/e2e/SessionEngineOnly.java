package com.runiverse.e2e;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

// 세션 엔진 구성(E2E_ENGINE=SESSION — 두 앱 · 러닝 DB · 엔진 스위치 SESSION)에서만 돈다.
// 구성은 run-e2e.sh가 정한다 — 두 구성 모두 CI에서 돈다(D-133)
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@EnabledIfEnvironmentVariable(named = "E2E_ENGINE", matches = "SESSION",
        disabledReason = "E2E_ENGINE=SESSION 구성에서만 돈다")
public @interface SessionEngineOnly {
}
