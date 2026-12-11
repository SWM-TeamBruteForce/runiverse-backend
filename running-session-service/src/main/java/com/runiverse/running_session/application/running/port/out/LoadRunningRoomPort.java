package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;

import java.util.Optional;

// 방과 참가자를 잠그지 않고 읽는다 — 화면 조립처럼 상태를 바꾸지 않는 곳에서 쓴다
public interface LoadRunningRoomPort {

    Optional<RunningRoom> loadById(RunningRoomId runningRoomId);
}
