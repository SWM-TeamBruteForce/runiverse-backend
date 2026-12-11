package com.runiverse.running_service.application.running.port.out;

import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;

import java.util.List;

// 방 콤보 사본을 넣는다 — 번호는 메인 시퀀스, 자연키(방, 첫째, 둘째, 순번)가 있으면 넣지 않는다.
// 같은 자연키에 다른 값이 다시 와도 처음 넣은 값을 둔다. 반영 트랜잭션 안에서 부른다
public interface SaveRunningComboReplicaPort {

    void insertIfAbsent(RunningRoomId runningRoomId, List<RunningComboReplica> combos);
}
