package com.runiverse.running_session.presentation.running.websocket.message;

import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;

import java.time.LocalDateTime;
import java.util.List;

// RUNNING_WAIT의 ack(api-spec 5-C, D-119) — 소개 · 평균 페이스는 앱이 확정 때 받은 RoomInfo에서 찾는다
public record RunningWaitingPayload(
        Long runningRoomId,
        LocalDateTime scheduledStartAt,
        Integer targetDistanceMeters,
        List<Player> players
) {

    public record Player(String userId, String nickname, String profileImageUrl) {
    }

    public static RunningWaitingPayload from(GetRunningWaitingResult waiting) {
        return new RunningWaitingPayload(
                waiting.runningRoomId(),
                waiting.scheduledStartAt(),
                waiting.targetDistanceMeters(),
                waiting.players().stream()
                        .map(player -> new Player(player.userId().toString(), player.nickname(),
                                player.profileImageUrl()))
                        .toList());
    }
}
