package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.combo.RunningCombo;

import java.util.List;

// 방 콤보를 메인에 보낸다(api-spec 14-4) — 콤보를 러닝 DB에 옮기는 트랜잭션 안에서 부른다(아웃박스, 함께 커밋된다).
// FINISHED로 닫힌 방마다 한 번이다 — 콤보가 없으면 빈 목록. CANCELLED 방은 보내지 않는다(D-121)
public interface PublishRoomCombosPort {

    void publish(Long runningRoomId, List<RunningCombo> combos);
}
