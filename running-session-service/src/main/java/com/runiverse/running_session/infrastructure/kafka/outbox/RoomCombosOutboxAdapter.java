package com.runiverse.running_session.infrastructure.kafka.outbox;

import com.runiverse.running_session.application.running.common.ComboRoutes;
import com.runiverse.running_session.application.running.port.out.PublishRoomCombosPort;
import com.runiverse.running_session.domain.running.combo.RunningCombo;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 방 콤보를 아웃박스에 쓴다 — 본문은 api-spec 14-4(snake_case), 메인과 맞춘 계약이라 이름을 바꾸지 않는다.
// 참가자 결과(14-3)와 같은 토픽 · 같은 방 key라 그 방의 마지막 결과 뒤에 간다.
// 크기 검사는 두지 않는다 — 콤보 하나가 경로 점 combo_count개라 방 하나가 1 MB에 닿으려면 수만 회가 필요하다
@Component
@RequiredArgsConstructor
public class RoomCombosOutboxAdapter implements PublishRoomCombosPort {

    private static final String TOPIC = ParticipantResultOutboxAdapter.TOPIC;
    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "ROOM_COMBOS";

    private final OutboxEventWriter outboxEventWriter;

    @Override
    public void publish(Long runningRoomId, List<RunningCombo> combos) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schema_version", SCHEMA_VERSION);
        payload.put("event_type", EVENT_TYPE);
        payload.put("running_room_id", runningRoomId);
        payload.put("combos", combos.stream().map(RoomCombosOutboxAdapter::combo).toList());
        outboxEventWriter.write(AggregateType.RUNNING_ROOM, runningRoomId.toString(), TOPIC, payload);
    }

    private static Map<String, Object> combo(RunningCombo combo) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("first_user_id", combo.getFirstUserId().value().toString());
        body.put("second_user_id", combo.getSecondUserId().value().toString());
        body.put("segment_number", combo.getSegmentNumber().value());
        body.put("combo_count", combo.getComboCount().value());
        // 기록이 없는 참가자는 경로가 없다 — 키는 빼지 않고 null로 싣는다
        body.put("first_route_polyline", ComboRoutes.encode(combo.getFirstRoute()));
        body.put("second_route_polyline", ComboRoutes.encode(combo.getSecondRoute()));
        body.put("start_at", OutboxEventWriter.offsetTime(combo.getPeriod().startAt()));
        body.put("end_at", OutboxEventWriter.offsetTime(combo.getPeriod().endAt()));
        return body;
    }
}
