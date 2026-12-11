package com.runiverse.running_session.presentation.running.kafka;

import com.runiverse.running_session.application.running.command.confirmroom.ConfirmRunningRoomCommand;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;

// 방 확정 메시지를 검사해 Command로 옮긴다. 계약 위반은 건너뛰지 않고 예외로 올린다 — 빠지면 그 방이 세션에 없어서
// 오류 처리기(KafkaConsumerConfig)가 보관 표에 남긴다(14-1 「보관 + 알람」). 값의 범위 · 순서는 도메인이 본다
@Component
@RequiredArgsConstructor
public class RoomConfirmedMessageMapper {

    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "ROOM_CONFIRMED";

    private final JsonMapper jsonMapper;

    public ConfirmRunningRoomCommand toCommand(ConsumerRecord<String, String> record) {
        // 1. 이벤트 키
        String eventId = KafkaEventIds.of(record)
                .orElseThrow(() -> new InvalidRoomConfirmedMessageException("헤더 id 없음 또는 형식 불일치"));

        // 2. 본문 — 모르는 버전은 처리하지 않고 보관한다(14 공통 규칙)
        RoomConfirmedMessage message = read(record);
        if (!Objects.equals(message.schemaVersion(), SCHEMA_VERSION) || !EVENT_TYPE.equals(message.eventType())) {
            throw new InvalidRoomConfirmedMessageException("모르는 schema_version 또는 event_type");
        }

        // 3. 대상 — 본문의 방과 Kafka key가 같아야 한다(같은 방은 같은 파티션)
        if (message.runningRoomId() == null || !message.runningRoomId().toString().equals(record.key())) {
            throw new InvalidRoomConfirmedMessageException("방 번호 없음 또는 key 불일치");
        }

        // 4. 필수 값
        if (message.roomType() == null || message.startAt() == null || message.maxPlayerCount() == null
                || message.cooldowns() == null || message.cooldowns().leaveSeconds() == null
                || message.cooldowns().earlyFinishSeconds() == null) {
            throw new InvalidRoomConfirmedMessageException("방 필수 값 없음");
        }
        if (message.players() == null || message.players().stream().anyMatch(RoomConfirmedMessageMapper::missing)) {
            throw new InvalidRoomConfirmedMessageException("참가자 필수 값 없음");
        }

        List<ConfirmRunningRoomCommand.Player> players = message.players().stream()
                .map(player -> new ConfirmRunningRoomCommand.Player(player.userId(), player.runningPlayerId(),
                        player.weightKg(), player.profile().nickname(), player.profile().profileImageKey()))
                .toList();
        return new ConfirmRunningRoomCommand(record.topic(), eventId, message.runningRoomId(),
                RunningRoomType.from(message.roomType()), toLocal(message.startAt()),
                toLocal(message.matchingClosedAt()), toLocal(message.forceFinishAt()), message.targetDistance(),
                message.maxPlayerCount(), message.cooldowns().leaveSeconds(),
                message.cooldowns().earlyFinishSeconds(), players, record.value(), occurredAt(record));
    }

    // 레코드 시각이 없으면(-1) 잴 기준이 없다
    private static Instant occurredAt(ConsumerRecord<String, String> record) {
        return record.timestamp() < 0 ? null : Instant.ofEpochMilli(record.timestamp());
    }

    private RoomConfirmedMessage read(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            throw new InvalidRoomConfirmedMessageException("본문 없음");
        }
        try {
            RoomConfirmedMessage message = jsonMapper.readValue(record.value(), RoomConfirmedMessage.class);
            if (message == null) {
                throw new InvalidRoomConfirmedMessageException("본문 없음");
            }
            return message;
        } catch (JacksonException e) {
            throw new InvalidRoomConfirmedMessageException("본문 형식 불일치", e);
        }
    }

    private static boolean missing(RoomConfirmedMessage.Player player) {
        return player == null || player.userId() == null || player.runningPlayerId() == null
                || player.weightKg() == null || player.profile() == null || player.profile().nickname() == null;
    }

    // 시각은 +09:00으로 오지만 같은 순간을 앱 시간대(JVM 기본, APP_TIME_ZONE)로 바꿔 둔다 — DB는 오프셋 없이 저장한다
    private static LocalDateTime toLocal(OffsetDateTime value) {
        return value == null ? null : value.atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime();
    }
}
