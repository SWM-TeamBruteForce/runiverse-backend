package com.runiverse.running_service.application.running.common;

import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

// 세션이 맡은 방이 러닝을 시작했는가(D-136) — 시작은 세션만 알아 메인 방은 닫힐 때까지 MATCHED, 참가자는 결과가 올 때까지 JOINED다.
// 그래서 시작 시각으로 본다
@Component
public class SessionRoomStartPolicy {

    public boolean hasStarted(RunningRoomStatus status, LocalDateTime startAt, LocalDateTime now) {
        return status == RunningRoomStatus.MATCHED && !now.isBefore(startAt);
    }
}
