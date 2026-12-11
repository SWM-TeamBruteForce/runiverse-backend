package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.record.RunningRecord;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;

import java.time.LocalDateTime;
import java.util.Optional;

// 참가자 하나의 끝(api-spec 14-3) — 끝낸 뒤의 방 · 참가자와, 남겼으면 기록.
// 방 상태 · 닫힌 시각은 이 결과 뒤의 값이다 — 메인은 같은 방에서 마지막으로 받은 결과의 방 상태를 쓴다
public record ParticipantResult(RunningRoom room, RoomPlayer player, Optional<FinalizedRecord> record) {

    // finalizedAt은 확정 시각 — 메인 사본의 created_at이 된다
    public record FinalizedRecord(RunningRecord record, CreatedRunningRecord ids, LocalDateTime finalizedAt) {
    }
}
