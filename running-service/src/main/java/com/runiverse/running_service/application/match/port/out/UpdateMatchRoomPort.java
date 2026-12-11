package com.runiverse.running_service.application.match.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;

import java.time.LocalDateTime;

public interface UpdateMatchRoomPort {

    // 합류로 바뀐 인원·평균 페이스·세션을 반영한다.
    // 초대 방이면 초대 행도 함께 맞춘다 — 받는 사람의 행이 보낸 사람별로 여러 개라
    // 하나만 저장되면 "같은 받는 사람의 행은 늘 같은 상태"가 깨진다
    void update(RunningRoom room);

    // 결과 반영 — 수락해 들어와 있던 받는 사람의 초대 행을 모두 LEFT로 바꾼다. 수락 상태가 아니면 그대로 둔다
    void markInvitationLeft(RunningRoomId runningRoomId, UserId inviteeId, LocalDateTime now);

    // 결과 반영 — 방이 아직 끝 상태가 아닐 때만 상태와 닫힌 시각을 적는다. 적었으면 true.
    // 방 애그리거트를 통째로 덮지 않는다(인원 · 평균 페이스는 확정 뒤 바꾸지 않는다)
    boolean closeIfOpen(RunningRoomId runningRoomId, RunningRoomStatus status, LocalDateTime closedAt,
                        LocalDateTime now);
}
