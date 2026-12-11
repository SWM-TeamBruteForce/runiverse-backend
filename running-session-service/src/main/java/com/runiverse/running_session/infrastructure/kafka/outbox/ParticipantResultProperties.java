package com.runiverse.running_session.infrastructure.kafka.outbox;

import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

// 참가자 결과 본문의 크기 상한 — 러닝 DB 커넥터의 프로듀서 한도(max.request.size)보다 작게 둔다.
// 넘는 행이 아웃박스에 들어가면 커넥터 태스크가 멈춰 그 뒤 결과가 모두 막힌다(api-spec 14-3 「크기」)
@ConfigurationProperties(prefix = "running-result")
@Validated
public record ParticipantResultProperties(@NotNull DataSize maxPayloadSize) {

}
