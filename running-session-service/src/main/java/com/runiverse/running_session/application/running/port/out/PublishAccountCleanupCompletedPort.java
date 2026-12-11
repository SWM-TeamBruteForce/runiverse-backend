package com.runiverse.running_session.application.running.port.out;

import java.util.Optional;
import java.util.UUID;

// 탈퇴 정리 완료(api-spec 14-6)를 메인에 보낸다 — 정산한 참가가 있으면 그 참가를 끝내는 트랜잭션 안에서 부른다(아웃박스).
// result는 이 요청에서 새로 정산한 결과다 — 정산할 것이 없었으면 비어 있다
public interface PublishAccountCleanupCompletedPort {

    void publish(UUID sagaId, UUID userId, Optional<ParticipantResult> result);
}
