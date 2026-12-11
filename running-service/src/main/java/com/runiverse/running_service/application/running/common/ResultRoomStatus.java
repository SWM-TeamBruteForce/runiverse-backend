package com.runiverse.running_service.application.running.common;

import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;

import java.util.Optional;

// 참가자 결과 뒤의 방 상태(api-spec 14-3 room.status) — 메인 사본은 시작됨을 모르니 진행 중은 방을 건드리지 않는다
public enum ResultRoomStatus {
    IN_PROGRESS,
    FINISHED,
    CANCELLED;

    // 닫힌 방이면 사본에 적을 끝 상태
    public Optional<RunningRoomStatus> closedStatus() {
        return switch (this) {
            case IN_PROGRESS -> Optional.empty();
            case FINISHED -> Optional.of(RunningRoomStatus.FINISHED);
            case CANCELLED -> Optional.of(RunningRoomStatus.CANCELLED);
        };
    }
}
