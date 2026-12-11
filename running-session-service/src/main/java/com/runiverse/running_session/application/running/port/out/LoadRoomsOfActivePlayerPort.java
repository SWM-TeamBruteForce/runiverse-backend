package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.room.RunningRoom;

import java.util.List;

// 그 사용자가 아직 끝나지 않은 참가로 들어 있는 방 — 보통 하나거나 없다. 방 행을 잠그고(번호 순) 참가자까지 읽는다
public interface LoadRoomsOfActivePlayerPort {

    List<RunningRoom> loadForUpdate(UserId userId);
}
