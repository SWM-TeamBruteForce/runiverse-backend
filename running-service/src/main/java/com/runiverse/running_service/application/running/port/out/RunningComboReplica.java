package com.runiverse.running_service.application.running.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;

import java.time.LocalDateTime;

// 세션이 방을 닫으며 보낸 콤보 한 건의 메인 사본 — 도메인을 거치지 않고 받은 값을 그대로 쓴다(D-111 7).
// 쌍은 정렬돼 온다(first < second) — 어기면 DB CHECK가 막는다. 시각은 앱 시간대 값이다
public record RunningComboReplica(
        UserId firstUserId,
        UserId secondUserId,
        int segmentNumber,
        int comboCount,
        String firstRoutePolyline,
        String secondRoutePolyline,
        LocalDateTime startAt,
        LocalDateTime endAt
) {
}
