package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;

// 방 상태와 참가자 한 명의 상태만 저장한다 — 시작처럼 한 사람의 요청이 방 · 자기 상태를 함께 바꿀 때
public interface UpdateRunningStatusPort {

    void updateStatus(RunningRoom room, RoomPlayer player);
}
