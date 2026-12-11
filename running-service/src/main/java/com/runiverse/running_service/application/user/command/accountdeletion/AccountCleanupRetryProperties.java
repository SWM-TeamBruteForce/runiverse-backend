package com.runiverse.running_service.application.user.command.accountdeletion;

import com.runiverse.running_service.domain.saga.vo.SagaRetryBackoff;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

// 탈퇴 정리 요청 다시 보내기(D-89 · D-127) — 주기 작업이 도는 간격은 스케줄러가 따로 읽는다(interval)
@ConfigurationProperties(prefix = "account-deletion.cleanup-retry")
@Validated
public record AccountCleanupRetryProperties(
        // 첫 다시 보내기까지 — 그 뒤 두 배씩 늘린다
        @NotNull Duration base,
        // 간격의 상한 — 여기까지 늘면 이 간격으로 계속 보낸다
        @NotNull Duration max,
        // 접수 뒤 이만큼 지나도 처리 중이면 멈춘 탈퇴로 센다 — 알람 기준
        @NotNull Duration stalledAfter
) {

    public SagaRetryBackoff backoff() {
        return new SagaRetryBackoff(base, max);
    }
}
