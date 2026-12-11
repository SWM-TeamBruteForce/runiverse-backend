package com.runiverse.running_session.application.running.query.snapshot;

import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

// RUNNING_STARTED가 나르는 스냅샷 — 메인과 같은 모양이다(api-spec 5-C)
public record GetRunningSnapshotResult(
        Long runningRoomId,
        // 방의 start_at이다 — 참가자가 실제로 RUNNING이 된 시각을 쓰면 사람마다 경과 시간이 달라진다
        LocalDateTime startedAt,
        // 목표 없는 솔로 방은 null
        Integer targetDistanceMeters,
        // 이하 요청한 본인 기준 — 서버가 받은 마지막 순번 + 1, 받은 좌표가 없으면 0
        long nextSequence,
        // 서버가 받은 마지막 좌표의 일시정지 구간 번호, 받은 좌표가 없으면 0
        int pauseSegment,
        List<Player> players,
        // 받는 사람이 낀 관계만. 겹치는 상대가 없으면 빈 목록이다
        List<ComboPeer> comboPeers
) {

    public record Player(
            UUID userId,
            String nickname,
            String profileImageUrl,
            int distanceMeters,
            Integer currentPaceSecondsPerKm,
            LiveRunningStatus status
    ) {
    }

    // RUNNING_COMBO_UPDATED의 peers와 같은 모양 — gapMeters가 양수면 상대가 앞이다
    public record ComboPeer(UUID userId, int gapMeters, int comboCount, int maxComboCount) {
    }
}
