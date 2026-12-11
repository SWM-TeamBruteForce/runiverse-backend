package com.runiverse.e2e;

import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

// 옛 엔진 구성(E2E_ENGINE=LEGACY — 지금 운영 모양, 세션 앱 없음 · 엔진 스위치 LEGACY)에서만 돈다.
// 구성은 run-e2e.sh가 정한다 — 두 구성 모두 CI에서 돈다(D-133)
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@EnabledIfEnvironmentVariable(named = "E2E_ENGINE", matches = "LEGACY",
        disabledReason = "E2E_ENGINE=LEGACY 구성에서만 돈다")
public @interface LegacyEngineOnly {
}
