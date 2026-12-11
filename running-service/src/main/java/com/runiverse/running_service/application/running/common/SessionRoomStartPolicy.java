package com.runiverse.running_service.application.running.common;

import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

// 세션이 맡은 방이 러닝을 시작했는가(D-136) — 시작은 세션만 알아 메인 방은 닫힐 때까지 MATCHED, 참가자는 결과가 올 때까지 JOINED다.
// 그래서 시작 시각으로 본다. 옛 엔진이면 늘 false다 — 방이 STARTED로 넘어가므로 부르는 쪽이 방 상태로 안다
@Component
@RequiredArgsConstructor
public class SessionRoomStartPolicy {

    private final LoadRunningEnginePort loadRunningEnginePort;

    // 스위치는 값이 갈릴 때만 읽는다 — 확정되지 않았거나 시작 전이면 조회가 없다
    public boolean hasStarted(RunningRoomStatus status, LocalDateTime startAt, LocalDateTime now) {
        return status == RunningRoomStatus.MATCHED
                && !now.isBefore(startAt)
                && loadRunningEnginePort.load().isSession();
    }
}
