package com.runiverse.running_session.application.running.command.roomstart;

import com.runiverse.running_session.application.running.port.in.StartRunningRoomUsecase;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.UpdateRunningRoomStatusPort;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

// 시작 시각 정각 — 아무도 시작 메시지를 보내지 않은 방을 STARTED로 올린다(메인 StartRunningRoomHandler와 같다).
// 먼저 붙은 참가자가 이미 올렸으면 할 일이 없다
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class StartRunningRoomHandler implements StartRunningRoomUsecase {

    private final LockRunningRoomPort lockRunningRoomPort;
    private final UpdateRunningRoomStatusPort updateRunningRoomStatusPort;

    @Override
    public void handle(StartRunningRoomCommand command) {
        RunningRoomId roomId = new RunningRoomId(command.runningRoomId());
        // 정각에 도착한 참가자의 시작이 같은 행을 고친다 — 잠그고 다시 읽어야 판정과 전이 사이에 끼어들지 않는다
        Optional<RunningRoom> locked = lockRunningRoomPort.lockById(roomId);
        if (locked.isEmpty()) {
            // 예약은 방 확정과 같은 트랜잭션에 들어가므로 방이 없을 수 없다 — 사람이 봐야 한다
            log.error("[러닝] 방 시작 건너뜀: 방 없음 - roomId={}", roomId.value());
            return;
        }
        RunningRoom room = locked.get();
        // 예약은 여러 인스턴스가 들고 있고 훑기도 있어 두 번 깰 수 있다 — 이 재확인이 곧 멱등성이다.
        // 먼저 붙은 참가자가 올린 방(STARTED)과 이미 닫힌 방도 여기서 걸러진다
        if (room.getStatus() != RunningRoomStatus.MATCHED) {
            return;
        }
        room.startOnSchedule();
        updateRunningRoomStatusPort.updateRoomStatus(room);
        log.info("[러닝] 방 시작 완료: 시작 예약 - roomId={}", roomId.value());
    }
}
