package com.runiverse.running_session.application.running.command.ready;

import com.runiverse.running_session.application.running.port.in.NotifyRunningReadyUsecase;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.PublishRunningReadyPort;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

// 곧 시작 통지 예약 — 방 상태는 바꾸지 않고 알리기만 한다(메인 NotifyRunningReadyHandler와 같은 판정).
// 받는 쪽은 러닝 WS의 대기 입장 연결이다(D-122)
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NotifyRunningReadyHandler implements NotifyRunningReadyUsecase {

    private final LoadRunningRoomPort loadRunningRoomPort;
    private final PublishRunningReadyPort publishRunningReadyPort;

    @Override
    public void handle(NotifyRunningReadyCommand command) {
        RunningRoomId roomId = new RunningRoomId(command.runningRoomId());
        // 잠그지 않는다 — 읽고 알리기만 해서 남의 갱신과 다툴 것이 없다
        Optional<RunningRoom> found = loadRunningRoomPort.loadById(roomId);
        if (found.isEmpty()) {
            log.error("[러닝] 시작 통지 건너뜀: 방 없음 - roomId={}", roomId.value());
            return;
        }
        RunningRoom room = found.get();
        // 누군가 먼저 시작했거나(STARTED) 이미 닫혔다 — 앱은 이미 러닝 화면이거나 갈 곳이 없다
        if (room.getStatus() != RunningRoomStatus.MATCHED || !room.hasActivePlayer()) {
            return;
        }
        publishRunningReadyPort.publish(roomId.value(), room.getStartAt());
    }
}
