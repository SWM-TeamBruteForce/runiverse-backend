package com.runiverse.running_service.application.running.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

// 세션에 넘기는 방 확정 내용(api-spec 14-1) — 값은 RoomConfirmedPublisher가 다 채우고 어댑터는 본문으로 옮기기만 한다
public record RoomConfirmed(
        RunningRoomId runningRoomId,
        RunningRoomType roomType,
        LocalDateTime startAt,
        LocalDateTime matchingClosedAt,   // SOLO는 null
        LocalDateTime forceFinishAt,      // SOLO는 null
        Integer targetDistanceMeters,     // 목표 없는 SOLO는 null
        int maxPlayerCount,
        Duration leaveCooldown,
        Duration earlyFinishCooldown,
        List<Player> players
) {

    public record Player(
            UserId userId,
            RunningPlayerId runningPlayerId,
            BigDecimal weightKg,
            String nickname,
            String profileImageKey   // 사진이 없으면 null
    ) {
    }
}
