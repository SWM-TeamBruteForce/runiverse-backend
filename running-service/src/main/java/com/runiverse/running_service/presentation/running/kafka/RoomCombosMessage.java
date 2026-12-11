package com.runiverse.running_service.presentation.running.kafka;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

// 방 콤보(event_type ROOM_COMBOS, api-spec 14-4)의 본문 — 세션과 맞춘 snake_case 계약이라 이름을 바꾸지 않는다.
// 필수 값이 빠졌는지는 RunningRoomResultMessageMapper가 본다
public record RoomCombosMessage(
        @JsonProperty("running_room_id") Long runningRoomId,
        @JsonProperty("combos") List<Combo> combos                        // 없으면 빈 배열
) implements RunningRoomResultMessage {

    public record Combo(
            @JsonProperty("first_user_id") UUID firstUserId,
            @JsonProperty("second_user_id") UUID secondUserId,
            @JsonProperty("segment_number") Integer segmentNumber,
            @JsonProperty("combo_count") Integer comboCount,
            @JsonProperty("first_route_polyline") String firstRoutePolyline,   // 없으면 null
            @JsonProperty("second_route_polyline") String secondRoutePolyline, // 없으면 null
            @JsonProperty("start_at") OffsetDateTime startAt,
            @JsonProperty("end_at") OffsetDateTime endAt
    ) {
    }
}
