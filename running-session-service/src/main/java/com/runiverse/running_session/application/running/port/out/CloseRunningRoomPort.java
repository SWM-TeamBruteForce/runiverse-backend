package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.RunningRoom;

// 닫힌 방의 상태 · 닫힌 시각을 저장한다 — 참가자 확정 없이 방만 닫힐 때(강제 종료). 앞서 잠가 읽은 방에만 부른다
public interface CloseRunningRoomPort {

    void close(RunningRoom room);
}
