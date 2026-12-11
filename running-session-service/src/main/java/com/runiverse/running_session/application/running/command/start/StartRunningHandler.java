package com.runiverse.running_session.application.running.command.start;

import com.runiverse.running_session.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_session.application.running.exception.RunningNotStartableException;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.port.in.StartRunningUsecase;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.UpdateRunningStatusPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.metric.vo.Distance;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

// 방 시작과 참가자 시작을 한 트랜잭션에서 한다. 앱은 첫 진입인지 다시 붙기인지 가리지 않고 같은 메시지를 보낸다.
// 세션은 메인을 부르지 않는다 — 방 확정으로 받은 행만 본다(D-97 · D-98)
@Component
@RequiredArgsConstructor
public class StartRunningHandler implements StartRunningUsecase {

    private final LockRunningRoomPort lockRunningRoomPort;
    private final UpdateRunningStatusPort updateRunningStatusPort;

    @Override
    @Transactional
    public StartRunningResult handle(StartRunningCommand command) {
        // 1. 방 확정이 아직 닿지 않은 방이면 바로 거절하고 아무것도 기억하지 않는다 — 앱이 잠시 뒤 다시 보낸다(D-98).
        //    방 행을 잠가 같은 방의 이탈 · 끝내기와 줄을 세운다
        RunningRoom room = lockRunningRoomPort.lockById(new RunningRoomId(command.runningRoomId()))
                .orElseThrow(RunningSessionUnavailableException::new);

        // 2. 나간 사람은 참가가 끝나(deleted_at) 돌아오지 못한다 — 끊겼다 붙은 것뿐이면 참가가 남아 이어 뛴다
        UserId userId = new UserId(command.userId());
        RoomPlayer player = room.activePlayerOf(userId).orElseThrow(NotRoomPlayerException::new);

        // 3. 도메인 예외는 WS 오류 코드가 없다 — 거절 사유는 모두 여기서 거른다
        ensureStartable(room);
        ensureStartable(player);

        // 4. 처음이면 방 · 참가자가 시작하고, 다시 붙기면 아무것도 바뀌지 않는다
        room.start(userId);
        updateRunningStatusPort.updateStatus(room, player);
        return new StartRunningResult(room.getRunningRoomId().value(),
                room.getTargetDistance().map(Distance::meters).orElse(null));
    }

    // 시작 시각 전이면 앱이 미리 보낸 것이고, 끝난 방은 되돌릴 수 없다
    private void ensureStartable(RunningRoom room) {
        if (LocalDateTime.now().isBefore(room.getStartAt())) {
            throw new RunningNotStartableException();
        }
        if (room.getStatus() != RunningRoomStatus.MATCHED && room.getStatus() != RunningRoomStatus.STARTED) {
            throw new RunningNotStartableException();
        }
    }

    // 끝나지 않은 참가는 JOINED · RUNNING뿐이다 — 그 밖의 값은 deleted_at이 빠진 데이터 이상이다
    private void ensureStartable(RoomPlayer player) {
        if (player.getStatus() != RunningPlayerStatus.JOINED && player.getStatus() != RunningPlayerStatus.RUNNING) {
            throw new RunningNotStartableException();
        }
    }
}
