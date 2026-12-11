package com.runiverse.running_service.presentation.running.kafka;

import com.runiverse.running_service.application.running.command.result.ApplyParticipantResultCommand;
import com.runiverse.running_service.application.running.command.roomcombo.ApplyRoomCombosCommand;
import com.runiverse.running_service.application.running.common.ParticipantEndReason;
import com.runiverse.running_service.application.running.common.ParticipantResult;
import com.runiverse.running_service.application.running.common.ResultRoomStatus;
import com.runiverse.running_service.application.running.port.out.RunningComboReplica;
import com.runiverse.running_service.application.running.port.out.RunningRecordReplica;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

// 러닝 결과 메시지를 검사해 Command로 옮긴다. 계약 위반은 건너뛰지 않고 예외로 올린다 — 빠지면 그 참가자의 기록 · 자리 · 방 상태가
// 메인에 없어서 오류 처리기(KafkaConsumerConfig)가 보관 표에 남긴다(14 「보관 + 알람」).
// 여기서는 형식(필수 값 · 허용값 · 번호 범위 · 배열 길이)을 보고, 내용(번호 연속 · 경로 이음 · 구간 인덱스 · 콤보 점 수)은
// 반영 쪽이 본다 — 탈퇴 정리 완료(14-6) · 대조도 같은 내용 검사를 타야 해서다(D-112 5)
@Component
@RequiredArgsConstructor
public class RunningRoomResultMessageMapper {

    private static final int SCHEMA_VERSION = 1;
    private static final String PARTICIPANT_RESULT = "PARTICIPANT_RESULT";
    private static final String ROOM_COMBOS = "ROOM_COMBOS";
    // 러닝 DB 번호의 시작 — 메인 번호와 겹치지 않는 구간이다(D-90)
    private static final long MIN_RUNNING_DB_ID = 1_000_000L;

    private final JsonMapper jsonMapper;

    // 헤더 id · 버전 · 이벤트 종류를 보고 본문을 그 종류로 읽는다
    public RunningRoomResultMessage read(ConsumerRecord<String, String> record) {
        // 1. 이벤트 키
        eventId(record);

        // 2. 본문 — 모르는 버전은 처리하지 않고 보관한다(14 공통 규칙)
        JsonNode body = readTree(record);
        JsonNode version = body.get("schema_version");
        if (version == null || !version.isInt() || version.intValue() != SCHEMA_VERSION) {
            throw new InvalidRunningRoomResultMessageException("모르는 schema_version");
        }

        // 3. 종류 — 같은 토픽에 이벤트 둘이 온다
        JsonNode eventType = body.get("event_type");
        String type = eventType != null && eventType.isString() ? eventType.stringValue() : "";
        return switch (type) {
            case PARTICIPANT_RESULT -> convert(body, ParticipantResultMessage.class);
            case ROOM_COMBOS -> convert(body, RoomCombosMessage.class);
            default -> throw new InvalidRunningRoomResultMessageException("모르는 event_type");
        };
    }

    public ApplyParticipantResultCommand toCommand(ConsumerRecord<String, String> record,
                                                   ParticipantResultMessage message) {
        String eventId = eventId(record);
        RunningRoomId roomId = roomId(message.runningRoomId(), record);

        // 4. 누구의 어느 참가인지 · 어떻게 끝났는지
        if (message.userId() == null || message.runningPlayerId() == null) {
            throw new InvalidRunningRoomResultMessageException("참가자 필수 값 없음");
        }
        UserId userId = new UserId(message.userId());
        ParticipantResult result = toResult(message, roomId, userId, endReason(message.endReason()));
        return new ApplyParticipantResultCommand(record.topic(), eventId, result, participantSummary(result),
                occurredAt(record));
    }

    // 탈퇴 정리 완료(14-6)의 result — 모양은 14-3에서 user_id를 뺀 것이라 봉투의 사용자로 채운다.
    // 정리 완료에 실린 정산은 언제나 탈퇴로 끝났다(D-124). key가 사용자라 방 번호는 key와 대지 않는다
    public ParticipantResult toAccountDeletionResult(ParticipantResultMessage message, UserId userId) {
        if (message.runningRoomId() == null || message.runningPlayerId() == null) {
            throw new InvalidRunningRoomResultMessageException("참가자 필수 값 없음");
        }
        ParticipantEndReason endReason = parse(ParticipantEndReason.class, message.endReason(), "모르는 end_reason");
        if (endReason != ParticipantEndReason.ACCOUNT_DELETION) {
            throw new InvalidRunningRoomResultMessageException("정리 완료의 end_reason이 ACCOUNT_DELETION이 아니다");
        }
        return toResult(message, new RunningRoomId(message.runningRoomId()), userId, endReason);
    }

    private ParticipantResult toResult(ParticipantResultMessage message, RunningRoomId roomId, UserId userId,
                                       ParticipantEndReason endReason) {
        RunningPlayerStatus finalStatus = finalStatus(message.finalStatus());

        // 5. 결과 뒤 방 상태 — 닫힌 시각은 끝 상태와 짝이다
        ParticipantResultMessage.Room room = message.room();
        ResultRoomStatus roomStatus = roomStatus(room);

        // 6. 기록 — 없으면(노쇼 · 시작 전 이탈) null
        RunningRecordReplica replica = message.record() == null
                ? null
                : toReplica(message.record(), roomId, userId);

        return new ParticipantResult(roomId, userId, message.runningPlayerId(), endReason,
                finalStatus, toLocal(message.cooldownUntil()), replica, roomStatus, toLocal(room.closedAt()));
    }

    public ApplyRoomCombosCommand toCommand(ConsumerRecord<String, String> record, RoomCombosMessage message) {
        String eventId = eventId(record);
        RunningRoomId roomId = roomId(message.runningRoomId(), record);

        // 4. 방 전체 콤보 — 없으면 빈 배열로 온다
        if (message.combos() == null || message.combos().stream().anyMatch(RunningRoomResultMessageMapper::missing)) {
            throw new InvalidRunningRoomResultMessageException("콤보 필수 값 없음");
        }
        List<RunningComboReplica> combos = message.combos().stream()
                .map(combo -> new RunningComboReplica(new UserId(combo.firstUserId()),
                        new UserId(combo.secondUserId()), combo.segmentNumber(), combo.comboCount(),
                        combo.firstRoutePolyline(), combo.secondRoutePolyline(),
                        toLocal(combo.startAt()), toLocal(combo.endAt())))
                .toList();

        ObjectNode summary = jsonMapper.createObjectNode();
        summary.put("running_room_id", roomId.value());
        summary.put("combo_count", combos.size());
        return new ApplyRoomCombosCommand(record.topic(), eventId, roomId, combos,
                jsonMapper.writeValueAsString(summary), occurredAt(record));
    }

    // 레코드 시각은 커넥터가 이벤트를 처리한 시각이다(platform 「러닝 DB CDC」 4) — WAL을 읽기까지의 지연은
    // 슬롯 지연 · heartbeat 알람이 본다. 시각이 없는 레코드(-1)는 반영 지연을 재지 않는다
    private static Instant occurredAt(ConsumerRecord<String, String> record) {
        return record.timestamp() < 0 ? null : Instant.ofEpochMilli(record.timestamp());
    }

    private static String eventId(ConsumerRecord<String, String> record) {
        return KafkaEventIds.of(record)
                .orElseThrow(() -> new InvalidRunningRoomResultMessageException("헤더 id 없음 또는 형식 불일치"));
    }

    private JsonNode readTree(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            throw new InvalidRunningRoomResultMessageException("본문 없음");
        }
        try {
            JsonNode body = jsonMapper.readTree(record.value());
            if (body == null || !body.isObject()) {
                throw new InvalidRunningRoomResultMessageException("본문 형식 불일치");
            }
            return body;
        } catch (JacksonException e) {
            throw new InvalidRunningRoomResultMessageException("본문 형식 불일치", e);
        }
    }

    private <T extends RunningRoomResultMessage> T convert(JsonNode body, Class<T> type) {
        try {
            return jsonMapper.treeToValue(body, type);
        } catch (JacksonException e) {
            throw new InvalidRunningRoomResultMessageException("본문 형식 불일치", e);
        }
    }

    // 본문의 방과 Kafka key가 같아야 한다 — 같은 방은 같은 파티션이라 결과 · 콤보가 차례대로 온다
    private static RunningRoomId roomId(Long runningRoomId, ConsumerRecord<String, String> record) {
        if (runningRoomId == null || !runningRoomId.toString().equals(record.key())) {
            throw new InvalidRunningRoomResultMessageException("방 번호 없음 또는 key 불일치");
        }
        return new RunningRoomId(runningRoomId);
    }

    // 탈퇴 정산은 정리 완료(14-6)에만 실린다 — 결과 토픽으로 오면 사가를 거치지 않은 정산이다
    private static ParticipantEndReason endReason(String value) {
        ParticipantEndReason endReason = parse(ParticipantEndReason.class, value, "모르는 end_reason");
        if (endReason == ParticipantEndReason.ACCOUNT_DELETION) {
            throw new InvalidRunningRoomResultMessageException("end_reason ACCOUNT_DELETION은 정리 완료(14-6)에서만 온다");
        }
        return endReason;
    }

    private static RunningPlayerStatus finalStatus(String value) {
        RunningPlayerStatus finalStatus = parse(RunningPlayerStatus.class, value, "모르는 final_status");
        if (!finalStatus.isTerminal()) {
            throw new InvalidRunningRoomResultMessageException("final_status가 끝 상태가 아니다");
        }
        return finalStatus;
    }

    private static ResultRoomStatus roomStatus(ParticipantResultMessage.Room room) {
        if (room == null) {
            throw new InvalidRunningRoomResultMessageException("방 상태 없음");
        }
        ResultRoomStatus status = parse(ResultRoomStatus.class, room.status(), "모르는 room.status");
        boolean closed = status.closedStatus().isPresent();
        if (closed != (room.closedAt() != null)) {
            throw new InvalidRunningRoomResultMessageException("room.closed_at이 방 상태와 짝이 맞지 않는다");
        }
        return status;
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String reason) {
        if (value == null) {
            throw new InvalidRunningRoomResultMessageException(reason);
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException e) {
            throw new InvalidRunningRoomResultMessageException(reason, e);
        }
    }

    private static RunningRecordReplica toReplica(ParticipantResultMessage.RecordBody body, RunningRoomId roomId,
                                                  UserId userId) {
        if (Stream.of(body.runningRecordId(), body.finalizedAt(), body.startAt(), body.endAt(),
                        body.totalDistance(), body.totalDuration(), body.avgPace(), body.totalCalories(),
                        body.weatherCode(), body.temperature(), body.gpsTrackKey(), body.segments(), body.splits())
                .anyMatch(Objects::isNull)) {
            throw new InvalidRunningRoomResultMessageException("기록 필수 값 없음");
        }
        if (body.runningRecordId() < MIN_RUNNING_DB_ID) {
            throw new InvalidRunningRoomResultMessageException("기록 번호가 러닝 DB 번호 범위 밖이다");
        }
        return new RunningRecordReplica(body.runningRecordId(), roomId, userId, toLocal(body.finalizedAt()),
                toLocal(body.startAt()), toLocal(body.endAt()), body.totalDistance(), body.totalDuration(),
                body.avgPace(), body.avgCadence(), body.totalElevationGain(), body.totalCalories(),
                body.weatherCode(), body.temperature(), body.gpsTrackKey(), toSegments(body.segments()),
                toSplits(body.splits()));
    }

    // 조각은 받은 번호를 그대로 쓴다 — 번호가 겹치면 어느 조각에 구간을 붙일지 모른다
    private static List<RunningRecordReplica.Segment> toSegments(List<ParticipantResultMessage.Segment> segments) {
        Set<Long> seen = new HashSet<>();
        List<RunningRecordReplica.Segment> result = new ArrayList<>(segments.size());
        for (ParticipantResultMessage.Segment segment : segments) {
            if (segment == null || segment.runningSegmentId() == null || segment.segmentNumber() == null
                    || segment.routePolyline() == null) {
                throw new InvalidRunningRoomResultMessageException("조각 필수 값 없음");
            }
            if (segment.runningSegmentId() < MIN_RUNNING_DB_ID) {
                throw new InvalidRunningRoomResultMessageException("조각 번호가 러닝 DB 번호 범위 밖이다");
            }
            if (!seen.add(segment.runningSegmentId())) {
                throw new InvalidRunningRoomResultMessageException("조각 번호가 겹친다");
            }
            result.add(new RunningRecordReplica.Segment(segment.runningSegmentId(), segment.segmentNumber(),
                    segment.routePolyline()));
        }
        return result;
    }

    // 배열 길이가 모두 같아야 i번째끼리 구간 하나가 된다. 케이던스 · 고도 변화만 원소가 null일 수 있다
    private static List<RunningRecordReplica.Split> toSplits(ParticipantResultMessage.Splits splits) {
        List<List<?>> required = Arrays.asList(splits.runningSegmentId(), splits.splitNumber(), splits.distance(),
                splits.duration(), splits.avgPace(), splits.calories(), splits.routeStartIndex(),
                splits.routeEndIndex(), splits.startAt(), splits.endAt());
        List<List<?>> nullable = Arrays.asList(splits.avgCadence(), splits.elevationChange());
        if (Stream.concat(required.stream(), nullable.stream()).anyMatch(Objects::isNull)) {
            throw new InvalidRunningRoomResultMessageException("구간 배열 없음");
        }
        int size = splits.splitNumber().size();
        if (Stream.concat(required.stream(), nullable.stream()).anyMatch(column -> column.size() != size)) {
            throw new InvalidRunningRoomResultMessageException("구간 배열 길이가 다르다");
        }
        if (required.stream().anyMatch(column -> column.stream().anyMatch(Objects::isNull))) {
            throw new InvalidRunningRoomResultMessageException("구간 필수 값 없음");
        }
        List<RunningRecordReplica.Split> result = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            result.add(new RunningRecordReplica.Split(splits.runningSegmentId().get(i), splits.splitNumber().get(i),
                    splits.distance().get(i), splits.duration().get(i), splits.avgPace().get(i),
                    splits.avgCadence().get(i), splits.elevationChange().get(i), splits.calories().get(i),
                    splits.routeStartIndex().get(i), splits.routeEndIndex().get(i),
                    toLocal(splits.startAt().get(i)), toLocal(splits.endAt().get(i))));
        }
        return result;
    }

    private static boolean missing(RoomCombosMessage.Combo combo) {
        return combo == null || combo.firstUserId() == null || combo.secondUserId() == null
                || combo.segmentNumber() == null || combo.comboCount() == null
                || combo.startAt() == null || combo.endAt() == null;
    }

    // inbox에는 본문 대신 요약을 남긴다 — 구간 배열 때문에 본문이 1 MB를 넘을 수 있다(D-110 4)
    private String participantSummary(ParticipantResult result) {
        ObjectNode summary = jsonMapper.createObjectNode();
        summary.put("running_room_id", result.runningRoomId().value());
        summary.put("user_id", result.userId().value().toString());
        summary.put("running_player_id", result.runningPlayerId());
        summary.put("end_reason", result.endReason().name());
        result.findRecord().ifPresentOrElse(record -> {
            summary.put("running_record_id", record.runningRecordId());
            summary.put("split_count", record.splits().size());
        }, () -> {
            summary.putNull("running_record_id");
            summary.put("split_count", 0);
        });
        return jsonMapper.writeValueAsString(summary);
    }

    // 시각은 +09:00으로 오지만 같은 순간을 앱 시간대(JVM 기본, APP_TIME_ZONE)로 바꿔 둔다 — DB는 오프셋 없이 저장한다
    private static LocalDateTime toLocal(OffsetDateTime value) {
        return value == null ? null : value.atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
    }
}
