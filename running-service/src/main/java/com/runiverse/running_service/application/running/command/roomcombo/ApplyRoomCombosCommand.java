package com.runiverse.running_service.application.running.command.roomcombo;

import com.runiverse.running_service.application.running.port.out.RunningComboReplica;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;

import java.time.Instant;
import java.util.List;

public record ApplyRoomCombosCommand(
        String topic,                   // 받은 토픽 — inbox 키 앞부분
        String eventId,                 // 헤더 id — 같은 이벤트를 두 번 넣지 않게 거르는 키
        RunningRoomId runningRoomId,
        List<RunningComboReplica> combos,   // 방 전체 콤보 — 없으면 빈 목록
        String summary,                 // inbox에 남길 요약 JSON — 방 · 콤보 수(D-112 11)
        Instant occurredAt              // Kafka 레코드 시각 — 반영 지연의 시작. 없으면 null
) {

    public ApplyRoomCombosCommand {
        combos = List.copyOf(combos);
    }
}
