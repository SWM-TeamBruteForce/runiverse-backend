package com.runiverse.running_session.infrastructure.kafka.outbox;

import com.runiverse.running_session.application.running.port.out.ParticipantResult.FinalizedRecord;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishParticipantResultPort;
import com.runiverse.running_session.domain.running.record.RunningRecord;
import com.runiverse.running_session.domain.running.record.RunningSegment;
import com.runiverse.running_session.domain.running.record.RunningSplit;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

// 참가자 결과를 아웃박스에 쓴다 — 본문은 api-spec 14-3(snake_case), 메인과 맞춘 계약이라 이름을 바꾸지 않는다.
// key는 방 번호라 같은 방의 결과 · 방 콤보가 같은 파티션으로 가 순서가 지켜진다
@Slf4j
@Component
@RequiredArgsConstructor
public class ParticipantResultOutboxAdapter implements PublishParticipantResultPort {

    static final String TOPIC = "running-room.result";
    static final String OVERSIZED = "runiverse.running.result.oversized";
    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "PARTICIPANT_RESULT";
    // 계약의 방 상태 — 열린 방(MATCHED · STARTED)은 메인 쪽 이름 하나로 싣는다
    private static final String IN_PROGRESS = "IN_PROGRESS";

    private final OutboxEventWriter outboxEventWriter;
    private final ParticipantResultProperties properties;
    private final JsonMapper jsonMapper;
    private final MeterRegistry meterRegistry;

    @Override
    public void publish(ParticipantResult result) {
        RoomPlayer player = result.player();
        Long roomId = result.room().getRunningRoomId().value();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schema_version", SCHEMA_VERSION);
        payload.put("event_type", EVENT_TYPE);
        payload.put("running_room_id", roomId);
        payload.put("user_id", player.getUserId().value().toString());
        payload.putAll(resultFields(result));

        checkSize(payload, roomId, player);
        outboxEventWriter.write(AggregateType.RUNNING_ROOM, roomId.toString(), TOPIC, payload);
    }

    // 결과 본문에서 schema_version · event_type · running_room_id · user_id를 뺀 나머지 — 탈퇴 정리 완료(14-6)의
    // result도 이 모양이다(running_room_id는 그쪽이 result 안에 싣는다)
    static Map<String, Object> resultFields(ParticipantResult result) {
        RunningRoom room = result.room();
        RoomPlayer player = result.player();

        Map<String, Object> roomBody = new LinkedHashMap<>();
        roomBody.put("status", roomStatus(room.getStatus()));
        roomBody.put("closed_at", OutboxEventWriter.offsetTime(room.getCloseAt().orElse(null)));

        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("running_player_id", player.getRunningPlayerId().value());
        fields.put("end_reason", player.getEndReason().orElseThrow().name());
        fields.put("final_status", player.getStatus().name());
        // 없으면 null — 키는 빼지 않는다
        fields.put("cooldown_until", OutboxEventWriter.offsetTime(player.getCooldownUntil().orElse(null)));
        fields.put("record", result.record().map(ParticipantResultOutboxAdapter::record).orElse(null));
        fields.put("room", roomBody);
        return fields;
    }

    // 넘는 본문은 쓰지 않고 확정을 실패시킨다 — 쓰면 커넥터가 멈춰 다른 방의 결과까지 막힌다.
    // 분석 상한(500km)이라 실제로는 닿지 않는 안전장치다. 재는 값은 압축 전 JSON이다(프로듀서 한도도 압축 전에 잰다)
    void checkSize(Map<String, Object> payload, Long roomId, RoomPlayer player) {
        int bytes = jsonMapper.writeValueAsBytes(payload).length;
        long limit = properties.maxPayloadSize().toBytes();
        if (bytes > limit) {
            meterRegistry.counter(OVERSIZED).increment();
            log.error("[러닝] 참가자 결과 쓰기 실패: 크기 상한 초과 - roomId={}, userId={}, bytes={}, limit={}",
                    roomId, player.getUserId().value(), bytes, limit);
            throw new IllegalStateException("참가자 결과가 크기 상한을 넘는다: " + bytes + " > " + limit);
        }
    }

    private static Map<String, Object> record(FinalizedRecord finalized) {
        RunningRecord record = finalized.record();
        Map<Integer, Long> segmentIds = finalized.ids().segmentIds();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("running_record_id", finalized.ids().runningRecordId());
        body.put("finalized_at", OutboxEventWriter.offsetTime(finalized.finalizedAt()));
        body.put("start_at", OutboxEventWriter.offsetTime(record.getPeriod().startAt()));
        body.put("end_at", OutboxEventWriter.offsetTime(record.getPeriod().endAt()));
        body.put("total_distance", record.getTotalDistance().meters());
        body.put("total_duration", record.getTotalDuration().seconds());
        body.put("avg_pace", record.getAvgPace().secondsPerKm());
        body.put("avg_cadence", record.getAvgCadence().map(cadence -> cadence.stepsPerMinute()).orElse(null));
        body.put("total_elevation_gain", record.getTotalElevationGain().map(gain -> gain.meters()).orElse(null));
        body.put("total_calories", record.getTotalCalories().kcal());
        body.put("weather_code", record.getWeatherCode().value());
        body.put("temperature", record.getTemperature().celsius());
        body.put("gps_track_key", record.getGpsTrackKey().value());
        body.put("segments", record.getSegments().stream().map(segment -> segment(segment, segmentIds)).toList());
        body.put("splits", splits(record.getSplits(), segmentIds));
        return body;
    }

    private static Map<String, Object> segment(RunningSegment segment, Map<Integer, Long> segmentIds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("running_segment_id", segmentIds.get(segment.getSegmentNumber().value()));
        body.put("segment_number", segment.getSegmentNumber().value());
        body.put("route_polyline", segment.getRoutePolyline().value());
        return body;
    }

    // 구간은 필드별 배열로 싣는다 — 같은 순서의 i번째가 구간 하나다. 키 이름을 구간마다 되풀이하지 않아 본문이 작다(D-92)
    private static Map<String, Object> splits(List<RunningSplit> splits, Map<Integer, Long> segmentIds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("running_segment_id", column(splits, split -> segmentIds.get(split.getSegmentNumber().value())));
        body.put("split_number", column(splits, split -> split.getSplitNumber().value()));
        body.put("distance", column(splits, split -> split.getDistance().meters()));
        body.put("duration", column(splits, split -> split.getDuration().seconds()));
        body.put("avg_pace", column(splits, split -> split.getAvgPace().secondsPerKm()));
        body.put("avg_cadence", column(splits,
                split -> split.getAvgCadence().map(cadence -> cadence.stepsPerMinute()).orElse(null)));
        body.put("elevation_change", column(splits,
                split -> split.getElevationChange().map(change -> change.meters()).orElse(null)));
        body.put("calories", column(splits, split -> split.getCalories().kcal()));
        body.put("route_start_index", column(splits, split -> split.getRouteRange().startIndex()));
        body.put("route_end_index", column(splits, split -> split.getRouteRange().endIndex()));
        body.put("start_at", column(splits, split -> OutboxEventWriter.offsetTime(split.getPeriod().startAt())));
        body.put("end_at", column(splits, split -> OutboxEventWriter.offsetTime(split.getPeriod().endAt())));
        return body;
    }

    // 원소는 null일 수 있다(케이던스 · 고도 변화) — Stream.toList는 null을 받는다
    private static List<Object> column(List<RunningSplit> splits, Function<RunningSplit, Object> value) {
        return splits.stream().map(value).toList();
    }

    private static String roomStatus(RunningRoomStatus status) {
        return switch (status) {
            case MATCHED, STARTED -> IN_PROGRESS;
            case FINISHED, CANCELLED -> status.name();
        };
    }
}
