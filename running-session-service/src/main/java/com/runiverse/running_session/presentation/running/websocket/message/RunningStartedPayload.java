package com.runiverse.running_session.presentation.running.websocket.message;

import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotResult;

import java.time.LocalDateTime;
import java.util.List;

// RUNNING_START의 ack — 메인과 같은 모양이다(api-spec 5-C). 진입과 다시 붙기에 똑같이 나간다
public record RunningStartedPayload(
        Long runningRoomId,
        LocalDateTime startedAt,
        Integer targetDistanceMeters,
        long nextSequence,
        int pauseSegment,
        List<Player> players,
        List<ComboPeer> comboPeers
) {

    public record Player(
            String userId,
            String nickname,
            String profileImageUrl,
            int distanceMeters,
            Integer currentPaceSecondsPerKm,
            // RUNNING | PAUSED | DISCONNECTED | FINISHED
            String status
    ) {
    }

    // RUNNING_COMBO_UPDATED의 peers와 같은 모양이다
    public record ComboPeer(String userId, int gapMeters, int comboCount, int maxComboCount) {
    }

    public static RunningStartedPayload from(GetRunningSnapshotResult snapshot) {
        return new RunningStartedPayload(
                snapshot.runningRoomId(),
                snapshot.startedAt(),
                snapshot.targetDistanceMeters(),
                snapshot.nextSequence(),
                snapshot.pauseSegment(),
                snapshot.players().stream()
                        .map(player -> new Player(
                                player.userId().toString(),
                                player.nickname(),
                                player.profileImageUrl(),
                                player.distanceMeters(),
                                player.currentPaceSecondsPerKm(),
                                player.status().name()))
                        .toList(),
                snapshot.comboPeers().stream()
                        .map(peer -> new ComboPeer(peer.userId().toString(), peer.gapMeters(),
                                peer.comboCount(), peer.maxComboCount()))
                        .toList());
    }
}
