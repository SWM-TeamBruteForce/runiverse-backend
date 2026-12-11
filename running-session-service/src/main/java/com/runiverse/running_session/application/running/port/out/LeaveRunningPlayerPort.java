package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;

// 확정 뒤 이탈 저장 — 나간 참가자 한 명(상태 · 끝난 이유 · 쿨다운 · 끝난 시각, 프로필 사본 지움)과
// 방(줄어든 인원, 0명이면 닫힌 상태 · 닫힌 시각)을 저장한다
public interface LeaveRunningPlayerPort {

    void leave(RunningRoom room, RoomPlayer player);
}
