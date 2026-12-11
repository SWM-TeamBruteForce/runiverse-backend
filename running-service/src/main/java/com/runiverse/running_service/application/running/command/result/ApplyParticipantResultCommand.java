package com.runiverse.running_service.application.running.command.result;

import com.runiverse.running_service.application.running.common.ParticipantResult;

import java.time.Instant;

public record ApplyParticipantResultCommand(
        String topic,                   // 받은 토픽 — inbox 키 앞부분(토픽마다 키를 정하는 쪽이 달라서)
        String eventId,                 // 헤더 id — 같은 이벤트를 두 번 반영하지 않게 거르는 키
        ParticipantResult result,
        String summary,                 // inbox에 남길 요약 JSON — 본문은 1 MB를 넘을 수 있어 남기지 않는다(D-110 4)
        Instant occurredAt              // Kafka 레코드 시각 — 반영 지연의 시작. 없으면 null
) {
}
