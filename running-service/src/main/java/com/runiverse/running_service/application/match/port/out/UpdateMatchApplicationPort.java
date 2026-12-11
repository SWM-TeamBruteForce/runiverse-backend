package com.runiverse.running_service.application.match.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.RunningPlayer;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;

import java.time.LocalDateTime;

public interface UpdateMatchApplicationPort {

    // 취소·이탈로 바뀐 status와 deleted_at을 반영한다
    void update(RunningPlayer player);

    // 세션이 정한 최종 상태를 사본에 적는다 — 상태 전이 규칙을 거치지 않는다(사본은 RUNNING을 모른다).
    // 잠근 참가 번호로 건다
    void writeResultStatus(RunningPlayerId runningPlayerId, RunningPlayerStatus status, LocalDateTime now);

    // 자리를 푼다 — 신청을 끝내고(deleted_at) 그 방의 배정 행 연결을 끈다. 배정 행도 잠근 참가 번호일 때만 끈다
    void releaseSeat(RunningRoomId runningRoomId, UserId userId, RunningPlayerId runningPlayerId,
                     LocalDateTime now);
}
