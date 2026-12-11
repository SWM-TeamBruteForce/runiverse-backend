package com.runiverse.running_service.application.running.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

// 세션이 확정한 기록의 메인 사본 — 기록 · 조각은 받은 번호(러닝 DB 번호)를 그대로 쓰고, 10 m 구간은 메인이 번호를 매긴다.
// 내용 검사는 반영 서비스가 도메인 RunningRecord로 먼저 한다. 시각은 앱 시간대 값이다
public record RunningRecordReplica(
        long runningRecordId,
        RunningRoomId runningRoomId,
        UserId userId,
        // 확정 시각 — 기록 · 조각 사본의 created_at
        LocalDateTime finalizedAt,
        LocalDateTime startAt,
        LocalDateTime endAt,
        int totalDistance,
        int totalDuration,
        int avgPace,
        Integer avgCadence,
        Integer totalElevationGain,
        int totalCalories,
        int weatherCode,
        BigDecimal temperature,
        String gpsTrackKey,
        List<Segment> segments,
        List<Split> splits
) {

    public RunningRecordReplica {
        segments = List.copyOf(segments);
        splits = List.copyOf(splits);
    }

    public record Segment(long runningSegmentId, int segmentNumber, String routePolyline) {
    }

    // 조각은 번호로 가리킨다 — 구간 인덱스는 그 조각 polyline의 좌표 번호다
    public record Split(long runningSegmentId, int splitNumber, int distance, int duration, int avgPace,
                        Integer avgCadence, Integer elevationChange, int calories,
                        int routeStartIndex, int routeEndIndex, LocalDateTime startAt, LocalDateTime endAt) {
    }
}
