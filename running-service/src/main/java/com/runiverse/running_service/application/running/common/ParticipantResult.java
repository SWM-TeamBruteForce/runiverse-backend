package com.runiverse.running_service.application.running.common;

import com.runiverse.running_service.application.running.port.out.RunningRecordReplica;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;

import java.time.LocalDateTime;
import java.util.Optional;

// 세션이 확정한 참가자 하나의 결과 — 결과 토픽(14-3) · 탈퇴 정리 완료(14-6) · 대조가 같은 모양으로 반영 서비스에 넘긴다.
// 형식 검사(허용값 · 번호 범위 · 배열 길이)는 만드는 쪽(매퍼)이 끝냈다. 시각은 앱 시간대 값이다
public record ParticipantResult(
        RunningRoomId runningRoomId,
        UserId userId,
        long runningPlayerId,
        ParticipantEndReason endReason,
        RunningPlayerStatus finalStatus,
        // 페널티 쿨다운이 끝나는 절대 시각 — 없으면 null
        LocalDateTime cooldownUntil,
        // 기록이 없으면(노쇼 · 시작 전 이탈) null
        RunningRecordReplica record,
        ResultRoomStatus roomStatus,
        // 방이 닫혔으면 닫힌 시각, 진행 중이면 null
        LocalDateTime roomClosedAt
) {

    public Optional<LocalDateTime> findCooldownUntil() {
        return Optional.ofNullable(cooldownUntil);
    }

    public Optional<RunningRecordReplica> findRecord() {
        return Optional.ofNullable(record);
    }
}
