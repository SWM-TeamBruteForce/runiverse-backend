package com.runiverse.running_session.application.running.command.leave;

import com.runiverse.running_session.application.running.common.RunningComboArchiver;
import com.runiverse.running_session.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_session.application.running.exception.RunningLeaveUnavailableException;
import com.runiverse.running_session.application.running.exception.RunningNotLeavableException;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.port.in.LeaveRunningRoomUsecase;
import com.runiverse.running_session.application.running.port.out.LeaveRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishParticipantResultPort;
import com.runiverse.running_session.application.running.port.out.PublishRunningMembersPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Optional;

// 확정 뒤 이탈(RUNNING_LEAVE, D-73 · D-123) — 세션 혼자 판정하고 메인은 참가자 결과(14-3)를 따라 적는다.
// 방 행을 잠가 같은 참가자의 RUNNING_START · 끝내기 · 강제 종료와 줄을 세운다.
// 쿨다운 · 자리 · 초대 LEFT · 채팅 '나갔다' 줄 · 평균 페이스는 메인이 결과를 받아 고친다(D-112 8)
@Slf4j
@Service
@RequiredArgsConstructor
public class LeaveRunningRoomHandler implements LeaveRunningRoomUsecase {

    private final LockRunningRoomPort lockRunningRoomPort;
    private final LeaveRunningPlayerPort leaveRunningPlayerPort;
    private final PublishParticipantResultPort publishParticipantResultPort;
    private final PublishRunningMembersPort publishRunningMembersPort;
    private final RunningComboArchiver runningComboArchiver;

    @Override
    @Transactional
    public void handle(LeaveRunningRoomCommand command) {
        // 1. 방 확정이 아직 닿지 않은 방이면 거절한다 — 앱이 잠시 뒤 다시 보낸다(D-98)
        RunningRoom room = lockRunningRoomPort.lockById(new RunningRoomId(command.runningRoomId()))
                .orElseThrow(RunningSessionUnavailableException::new);

        // 2. 도메인 예외는 WS 오류 코드가 없다 — 거절 사유는 모두 여기서 거른다.
        //    이미 나간 사람은 참가가 끝나(deleted_at) 여기서 걸린다 — 다시 보낸 RUNNING_LEAVE도 같다
        UserId userId = new UserId(command.userId());
        RoomPlayer player = room.activePlayerOf(userId).orElseThrow(NotRoomPlayerException::new);
        if (room.getStatus().isTerminal()) {
            throw new RunningNotLeavableException();
        }
        if (player.getStatus() == RunningPlayerStatus.RUNNING) {
            throw new RunningLeaveUnavailableException();
        }

        // 3. 나가고 인원을 줄인다 — 0명이면 방이 취소로 닫힌다
        RoomPlayer left = room.leave(userId, LocalDateTime.now());
        leaveRunningPlayerPort.leave(room, left);
        // 4. 결과는 방을 바꾼 뒤에 쓴다 — 방이 닫혔으면 그 상태가 결과에 실려 메인이 방을 닫는다(D-72)
        publishParticipantResultPort.publish(new ParticipantResult(room, left, Optional.empty()));
        log.info("[러닝] 확정 뒤 이탈 완료 - roomId={}, userId={}, status={}, roomStatus={}",
                command.runningRoomId(), userId.value(), left.getStatus(), room.getStatus());

        // 5. 닫혔으면 콤보는 남길 기록이 없어 지운다(D-121). 남은 사람이 있으면 커밋 뒤 대기 멤버 변화를 알린다
        if (room.getStatus() == RunningRoomStatus.CANCELLED) {
            runningComboArchiver.discardAfterCommit(command.runningRoomId());
            return;
        }
        afterCommit(() -> publishRunningMembersPort.publish(command.runningRoomId()));
    }

    // 커밋 전에 알리면 다른 인스턴스가 아직 나가기 전의 방을 읽는다
    private static void afterCommit(Runnable task) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    task.run();
                }
            });
            return;
        }
        task.run();
    }
}
