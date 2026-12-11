package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;

// 끝내기 확정 — 끝낸 참가자 한 명(상태 · 끝난 이유 · 쿨다운 · 끝난 시각, 프로필 사본 지움)과
// 방(마지막 러너면 닫힌 상태 · 닫힌 시각)을 저장한다
public interface FinishRunningPlayerPort {

    void finish(RunningRoom room, RoomPlayer player);
}
