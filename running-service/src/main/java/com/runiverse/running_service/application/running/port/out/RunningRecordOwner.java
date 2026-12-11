package com.runiverse.running_service.application.running.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;

// 기록 번호의 주인 — 같은 번호가 이미 있을 때 같은 참가자의 것인지 가른다
public record RunningRecordOwner(RunningRoomId runningRoomId, UserId userId) {
}
