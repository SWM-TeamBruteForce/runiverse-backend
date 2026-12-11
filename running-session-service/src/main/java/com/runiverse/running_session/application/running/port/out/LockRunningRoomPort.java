package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;

import java.util.Optional;

// 방 행을 잠그고 참가자까지 애그리거트로 읽는다 — 참가자는 방을 거쳐서만 바뀌므로 방 잠금 하나로 줄을 세운다.
// 방 확정이 아직 닿지 않은 방이면 비어 있다
public interface LockRunningRoomPort {

    Optional<RunningRoom> lockById(RunningRoomId runningRoomId);
}
