package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.RunningRoom;

// 방 상태만 저장한다 — 시작 예약처럼 참가자 없이 방만 바뀔 때. 앞서 잠가 읽은 방에만 부른다
public interface UpdateRunningRoomStatusPort {

    void updateRoomStatus(RunningRoom room);
}
