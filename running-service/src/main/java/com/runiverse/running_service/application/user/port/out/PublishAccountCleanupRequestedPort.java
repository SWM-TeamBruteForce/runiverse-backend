package com.runiverse.running_service.application.user.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;

import java.time.LocalDateTime;
import java.util.UUID;

// 탈퇴 정리 요청(api-spec 14-5)을 러닝 세션에 보낸다 — 부르는 트랜잭션과 함께 커밋된다(아웃박스).
// 다시 보내도 같은 sagaId를 싣는다 — 세션은 이벤트 ID로 거르고, 이미 정리했으면 결과 없이 완료만 다시 보낸다
public interface PublishAccountCleanupRequestedPort {

    void publish(UUID sagaId, UserId userId, LocalDateTime requestedAt);
}
