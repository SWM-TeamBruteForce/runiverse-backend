package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.RunningRoom;

// 확정된 방을 '없을 때만 넣기'로 저장한다 — 방과 참가자를 함께 넣고 true, 같은 방 번호가 이미 있으면 아무것도 바꾸지 않고 false.
// 먼저 넣은 것이 이긴다 — 덮어쓰면 그사이 세션이 판정한 이탈 · 시작이 지워진다(14-1)
public interface SaveConfirmedRoomPort {

    boolean saveIfAbsent(RunningRoom room);
}
