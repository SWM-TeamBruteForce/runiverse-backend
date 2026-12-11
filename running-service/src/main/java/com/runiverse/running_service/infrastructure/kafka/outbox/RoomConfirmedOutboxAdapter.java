package com.runiverse.running_service.infrastructure.kafka.outbox;

import com.runiverse.running_service.application.running.port.out.PublishRoomConfirmedPort;
import com.runiverse.running_service.application.running.port.out.RoomConfirmed;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 방 확정을 아웃박스에 쓴다 — 본문은 api-spec 14-1(snake_case), 세션과 맞춘 계약이라 이름을 바꾸지 않는다.
// key는 방 번호라 같은 방의 이벤트는 같은 파티션으로 간다
@Component
@RequiredArgsConstructor
public class RoomConfirmedOutboxAdapter implements PublishRoomConfirmedPort {

    static final String TOPIC = "running-room.confirmed";
    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "ROOM_CONFIRMED";

    private final OutboxEventWriter outboxEventWriter;

    @Override
    public void publishConfirmed(RoomConfirmed roomConfirmed) {
        Map<String, Object> cooldowns = new LinkedHashMap<>();
        cooldowns.put("leave_seconds", roomConfirmed.leaveCooldown().toSeconds());
        cooldowns.put("early_finish_seconds", roomConfirmed.earlyFinishCooldown().toSeconds());

        Long roomId = roomConfirmed.runningRoomId().value();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schema_version", SCHEMA_VERSION);
        payload.put("event_type", EVENT_TYPE);
        payload.put("running_room_id", roomId);
        payload.put("room_type", roomConfirmed.roomType().name());
        payload.put("start_at", OutboxEventWriter.offsetTime(roomConfirmed.startAt()));
        // SOLO의 null 칸도 키는 빼지 않는다 — 세션은 키가 있고 값이 null인 것으로 읽는다
        payload.put("matching_closed_at", OutboxEventWriter.offsetTime(roomConfirmed.matchingClosedAt()));
        payload.put("force_finish_at", OutboxEventWriter.offsetTime(roomConfirmed.forceFinishAt()));
        payload.put("target_distance", roomConfirmed.targetDistanceMeters());
        payload.put("max_player_count", roomConfirmed.maxPlayerCount());
        payload.put("cooldowns", cooldowns);
        payload.put("players", players(roomConfirmed.players()));
        outboxEventWriter.write(AggregateType.RUNNING_ROOM, roomId.toString(), TOPIC, payload);
    }

    private List<Map<String, Object>> players(List<RoomConfirmed.Player> players) {
        return players.stream().map(player -> {
            Map<String, Object> profile = new LinkedHashMap<>();
            profile.put("nickname", player.nickname());
            profile.put("profile_image_key", player.profileImageKey());   // 사진이 없으면 null — 키는 빼지 않는다

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("user_id", player.userId().value().toString());
            body.put("running_player_id", player.runningPlayerId().value());
            body.put("weight_kg", player.weightKg());
            body.put("profile", profile);
            return body;
        }).toList();
    }
}
