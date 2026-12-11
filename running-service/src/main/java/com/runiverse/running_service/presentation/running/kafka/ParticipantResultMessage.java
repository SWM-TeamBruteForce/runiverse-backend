package com.runiverse.running_service.presentation.running.kafka;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// 참가자 결과(event_type PARTICIPANT_RESULT, api-spec 14-3)의 본문 — 세션과 맞춘 snake_case 계약이라 이름을 바꾸지 않는다.
// 필수 값이 빠졌는지는 RunningRoomResultMessageMapper가 본다(그래서 숫자도 감싼 타입이다)
public record ParticipantResultMessage(
        @JsonProperty("running_room_id") Long runningRoomId,
        @JsonProperty("user_id") UUID userId,
        @JsonProperty("running_player_id") Long runningPlayerId,
        @JsonProperty("end_reason") String endReason,
        @JsonProperty("final_status") String finalStatus,
        @JsonProperty("cooldown_until") OffsetDateTime cooldownUntil,   // 페널티가 없으면 null
        @JsonProperty("record") RecordBody record,                      // 기록이 없으면(노쇼 · 시작 전 이탈) null
        @JsonProperty("room") Room room
) implements RunningRoomResultMessage {

    public record RecordBody(
            @JsonProperty("running_record_id") Long runningRecordId,
            @JsonProperty("finalized_at") OffsetDateTime finalizedAt,
            @JsonProperty("start_at") OffsetDateTime startAt,
            @JsonProperty("end_at") OffsetDateTime endAt,
            @JsonProperty("total_distance") Integer totalDistance,
            @JsonProperty("total_duration") Integer totalDuration,
            @JsonProperty("avg_pace") Integer avgPace,
            @JsonProperty("avg_cadence") Integer avgCadence,                  // 없으면 null
            @JsonProperty("total_elevation_gain") Integer totalElevationGain, // 없으면 null
            @JsonProperty("total_calories") Integer totalCalories,
            @JsonProperty("weather_code") Integer weatherCode,
            @JsonProperty("temperature") BigDecimal temperature,
            @JsonProperty("gps_track_key") String gpsTrackKey,
            @JsonProperty("segments") List<Segment> segments,
            @JsonProperty("splits") Splits splits
    ) {
    }

    public record Segment(
            @JsonProperty("running_segment_id") Long runningSegmentId,
            @JsonProperty("segment_number") Integer segmentNumber,
            @JsonProperty("route_polyline") String routePolyline
    ) {
    }

    // 10 m 구간을 필드별 배열로 싣는다 — 같은 순서의 i번째가 구간 하나다(D-92)
    public record Splits(
            @JsonProperty("running_segment_id") List<Long> runningSegmentId,
            @JsonProperty("split_number") List<Integer> splitNumber,
            @JsonProperty("distance") List<Integer> distance,
            @JsonProperty("duration") List<Integer> duration,
            @JsonProperty("avg_pace") List<Integer> avgPace,
            @JsonProperty("avg_cadence") List<Integer> avgCadence,            // 원소는 null일 수 있다
            @JsonProperty("elevation_change") List<Integer> elevationChange,  // 원소는 null일 수 있다
            @JsonProperty("calories") List<Integer> calories,
            @JsonProperty("route_start_index") List<Integer> routeStartIndex,
            @JsonProperty("route_end_index") List<Integer> routeEndIndex,
            @JsonProperty("start_at") List<OffsetDateTime> startAt,
            @JsonProperty("end_at") List<OffsetDateTime> endAt
    ) {
    }

    public record Room(
            @JsonProperty("status") String status,
            @JsonProperty("closed_at") OffsetDateTime closedAt               // 진행 중이면 null
    ) {
    }
}
