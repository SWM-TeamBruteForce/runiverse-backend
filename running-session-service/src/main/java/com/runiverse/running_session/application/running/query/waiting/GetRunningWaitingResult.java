package com.runiverse.running_session.application.running.query.waiting;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

// 소개 · 평균 페이스는 세션에 없다(D-97) — 앱은 확정 때 받은 RoomInfo에서 userId로 찾는다(D-119)
public record GetRunningWaitingResult(
        Long runningRoomId,
        LocalDateTime scheduledStartAt,
        // 목표 없는 솔로 방은 null
        Integer targetDistanceMeters,
        List<Player> players
) {

    public record Player(UUID userId, String nickname, String profileImageUrl) {
    }
}
