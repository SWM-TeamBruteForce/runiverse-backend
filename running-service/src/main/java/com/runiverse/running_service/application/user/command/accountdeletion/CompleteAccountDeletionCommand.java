package com.runiverse.running_service.application.user.command.accountdeletion;

import com.runiverse.running_service.application.running.common.ParticipantResult;

import java.util.Optional;
import java.util.UUID;

public record CompleteAccountDeletionCommand(
        String topic,                       // 받은 토픽 — inbox 키 앞부분
        String eventId,                     // 헤더 id — 같은 이벤트를 두 번 처리하지 않게 거르는 키
        UUID sagaId,
        UUID userId,
        Optional<ParticipantResult> result, // 이 요청에서 세션이 새로 정산한 결과 — 없으면 비어 있다
        String summary                      // inbox에 남길 요약 JSON — 결과 본문은 1 MB를 넘을 수 있어 남기지 않는다
) {
}
