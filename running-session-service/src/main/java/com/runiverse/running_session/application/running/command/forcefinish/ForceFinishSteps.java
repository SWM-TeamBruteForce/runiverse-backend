package com.runiverse.running_session.application.running.command.forcefinish;

import com.runiverse.running_session.application.running.common.RunningComboArchiver;
import com.runiverse.running_session.application.running.port.out.ClearPersistenceContextPort;
import com.runiverse.running_session.application.running.port.out.CloseRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.ExistsRunningRecordPort;
import com.runiverse.running_session.application.running.port.out.FinishRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishParticipantResultPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

// 강제 종료 알람의 잠금 안 단계 — 잠금 없이 본 결과로 '고칠 것이 있다'고 판단했을 때만 부른다(D-83).
// 잠그고 다시 읽은 값으로만 고친다 — 잠금 없이 읽은 사이에 본인 끝내기 · RUNNING_START가 끼었을 수 있다.
// S3 · 날씨가 드는 러너 확정은 여기서 하지 않는다 — 커밋 뒤 워커가 한다
@Slf4j
@Component
@RequiredArgsConstructor
public class ForceFinishSteps {

    private final ClearPersistenceContextPort clearPersistenceContextPort;
    private final LockRunningRoomPort lockRunningRoomPort;
    private final FinishRunningPlayerPort finishRunningPlayerPort;
    private final CloseRunningRoomPort closeRunningRoomPort;
    private final ExistsRunningRecordPort existsRunningRecordPort;
    private final PublishParticipantResultPort publishParticipantResultPort;
    private final RunningComboArchiver runningComboArchiver;

    // 안 나타난 사람을 노쇼로 끝내고, 뛰는 사람이 없으면 방도 닫는다. 남은 러너(RUNNING)를 돌려준다
    @Transactional
    public List<UserId> settle(RunningRoomId roomId) {
        // 알람이 잠금 없이 읽은 방 · 참가자가 같은 트랜잭션에 남아 있다 — 비우지 않으면 아래 잠금 조회가
        // 그 옛 객체를 돌려줘, 그사이 커밋된 RUNNING_START를 못 보고 뛰는 사람을 노쇼로 끝낸다
        clearPersistenceContextPort.flushAndClear();
        Optional<RunningRoom> locked = lockRunningRoomPort.lockById(roomId);
        if (locked.isEmpty()) {
            log.error("[러닝] 강제 종료 건너뜀: 방 없음 - roomId={}", roomId.value());
            return List.of();
        }
        RunningRoom room = locked.get();
        LocalDateTime now = LocalDateTime.now();
        // 방이 이미 닫혔어도 빠지지 않는다 — 남들이 끝내 방이 FINISHED가 된 뒤에도
        // 한 번도 시작하지 않은 참가자는 JOINED인 채로 남아 다음 러닝을 막는다
        List<RoomPlayer> noShows = room.leaveNoShows(now);
        List<UserId> runners = room.runners();
        // 뛰는 사람이 남았으면 방은 마지막 러너의 확정이 닫는다. 아무도 뛰지 않으면 닫아 줄 확정이 없다
        if (runners.isEmpty() && !room.getStatus().isTerminal()) {
            close(room, now);
        }
        // 방을 닫은 뒤에 결과를 쓴다 — 방이 닫혔으면 그 상태가 결과에 실려 메인이 방을 닫는다(D-72)
        noShows.forEach(noShow -> {
            finishRunningPlayerPort.finish(room, noShow);
            publishParticipantResultPort.publish(new ParticipantResult(room, noShow, Optional.empty()));
        });
        if (!noShows.isEmpty()) {
            log.info("[러닝] 강제 종료 노쇼 정리 완료 - roomId={}, noShowCount={}, roomStatus={}",
                    roomId.value(), noShows.size(), room.getStatus());
        }
        return runners;
    }

    // 끝내기와 같은 규칙이다 — 남길 기록이 있으면 FINISHED(콤보 보관), 없으면 CANCELLED(콤보 버림, D-121)
    private void close(RunningRoom room, LocalDateTime closedAt) {
        Long roomId = room.getRunningRoomId().value();
        boolean hasRecord = existsRunningRecordPort.existsInRoom(room.getRunningRoomId());
        room.close(hasRecord, closedAt);
        closeRunningRoomPort.close(room);
        if (hasRecord) {
            runningComboArchiver.archiveAfterCommit(roomId);
        } else {
            runningComboArchiver.discardAfterCommit(roomId);
        }
    }
}
