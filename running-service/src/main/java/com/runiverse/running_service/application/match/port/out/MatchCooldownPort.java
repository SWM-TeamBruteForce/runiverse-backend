package com.runiverse.running_service.application.match.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

public interface MatchCooldownPort {

    // 제재 대상 이탈 시 건다. 만료는 TTL이 알아서 하므로 해제 호출이 없다
    void start(UserId userId, Duration cooldown);

    // 해제 시각까지 건다 — 이미 더 늦게 풀리는 쿨다운이 있으면 그대로 두고, 지난 시각이면 아무것도 하지 않는다.
    // 세션이 보낸 결과를 반영할 때 쓴다 — 같은 결과를 다시 받아도 늘지 않는다
    void extendUntil(UserId userId, LocalDateTime until);

    // 남아 있으면 해제 시각을 준다 — 409 응답에 cooldownUntil로 실린다
    Optional<LocalDateTime> until(UserId userId);
}
