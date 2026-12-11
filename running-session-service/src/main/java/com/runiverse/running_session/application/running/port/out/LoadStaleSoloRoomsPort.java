package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;

import java.time.LocalDateTime;
import java.util.List;

// 시작 시각이 기준보다 앞인데 아직 닫히지 않은 혼자 달리기 방 — 방 번호 순으로 최대 limit개.
// 잠그지 않는다 — 방마다 강제 종료가 다시 보고 필요할 때만 잠근다
public interface LoadStaleSoloRoomsPort {

    List<RunningRoomId> loadStale(LocalDateTime startedBefore, int limit);
}
