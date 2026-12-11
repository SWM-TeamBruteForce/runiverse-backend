package com.runiverse.running_session.application.running.command.accountcleanup;

import com.runiverse.running_session.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_session.application.running.common.RunningComboArchiver;
import com.runiverse.running_session.application.running.port.out.LeaveRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.LoadRoomsOfActivePlayerPort;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishAccountCleanupCompletedPort;
import com.runiverse.running_session.application.running.port.out.PublishAccountConnectionClosePort;
import com.runiverse.running_session.application.running.port.out.PublishRunningMembersPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

// 탈퇴 정리의 트랜잭션 단계들 — 뛰는 사람의 정산은 끝내기(RunningFinisher)가 맡아 핸들러가 단계를 잇는다
@Slf4j
@Component
@RequiredArgsConstructor
public class AccountCleanupSteps {

    private final RecordInboxEventPort recordInboxEventPort;
    private final LoadRoomsOfActivePlayerPort loadRoomsOfActivePlayerPort;
    private final LeaveRunningPlayerPort leaveRunningPlayerPort;
    private final PublishAccountCleanupCompletedPort publishAccountCleanupCompletedPort;
    private final PublishAccountConnectionClosePort publishAccountConnectionClosePort;
    private final PublishRunningMembersPort publishRunningMembersPort;
    private final RunningComboArchiver runningComboArchiver;

    // 처음 받은 메시지만 처리한다 — 같은 메시지를 다시 받은 것이다(메인이 다시 보낸 요청은 헤더 id가 새것이다).
    // 처리 전에 따로 커밋한다 — 뛰는 사람의 정산은 끝내기 트랜잭션에서 끝나 한 트랜잭션에 묶을 수 없다.
    // 기록한 뒤 정리가 실패하면 이 메시지는 다시 처리하지 않는다 — 메인이 같은 saga로 다시 보낸다(D-89)
    @Transactional
    public boolean recordIfFirst(CleanUpAccountCommand command) {
        return recordInboxEventPort.recordIfAbsent(command.topic(), command.eventId(),
                command.userId().toString(), command.payload());
    }

    // 끝나지 않은 참가를 하나 정리한다. 시작하지 않은 참가면 여기서 나가고 정리 완료까지 쓴다.
    // 뛰는 참가면 아무것도 바꾸지 않고 방 번호를 돌려준다 — 끝내기 경로가 정산한다.
    // 참가가 둘 이상이면 시작 시각이 가장 이른 하나만 정리한다 — 정리 완료의 결과는 하나다.
    // 남은 참가는 메인이 넘긴 자리가 남은 것을 보고 다시 보낸 요청이 정리한다(D-93)
    @Transactional
    public Optional<Long> leaveOrFindRunning(UUID sagaId, UUID userIdValue) {
        UserId userId = new UserId(userIdValue);
        List<RunningRoom> rooms = loadRoomsOfActivePlayerPort.loadForUpdate(userId);
        // 연결은 모든 방 채널로 닫는다 — 커밋 뒤에 보내 다른 인스턴스가 바뀐 방을 읽게 한다
        rooms.forEach(room -> afterCommit(
                () -> publishAccountConnectionClosePort.publish(room.getRunningRoomId().value(), userIdValue)));
        Optional<RunningRoom> target = rooms.stream()
                .min(Comparator.comparing(RunningRoom::getStartAt)
                        .thenComparing(room -> room.getRunningRoomId().value()));
        if (target.isEmpty()) {
            publishAccountCleanupCompletedPort.publish(sagaId, userIdValue, Optional.empty());
            log.info("[러닝] 탈퇴 정리 완료: 정리할 참가 없음 - sagaId={}, userId={}", sagaId, userIdValue);
            return Optional.empty();
        }
        RunningRoom room = target.get();
        Long roomId = room.getRunningRoomId().value();
        RoomPlayer player = room.activePlayerOf(userId).orElseThrow();
        if (player.getStatus() == RunningPlayerStatus.RUNNING) {
            return Optional.of(roomId);
        }

        // 확정 뒤 이탈과 같다 — 인원을 줄이고 0명이면 방이 취소로 닫힌다. 결과는 정리 완료에만 싣는다(D-91)
        RoomPlayer left = room.leaveForAccountDeletion(userId, LocalDateTime.now());
        leaveRunningPlayerPort.leave(room, left);
        publishAccountCleanupCompletedPort.publish(sagaId, userIdValue,
                Optional.of(new ParticipantResult(room, left, Optional.empty())));
        log.info("[러닝] 탈퇴 정리 완료: 시작 전 참가 이탈 - sagaId={}, userId={}, roomId={}, status={}, roomStatus={}",
                sagaId, userIdValue, roomId, left.getStatus(), room.getStatus());
        if (room.getStatus() == RunningRoomStatus.CANCELLED) {
            runningComboArchiver.discardAfterCommit(roomId);
            return Optional.empty();
        }
        afterCommit(() -> publishRunningMembersPort.publish(roomId));
        return Optional.empty();
    }

    // 뛰던 참가를 정산하러 갔더니 그 사이 다른 종료가 끝냈다 — 그 결과는 참가자 결과로 이미 나갔다
    @Transactional
    public void completeWithoutResult(UUID sagaId, UUID userId) {
        publishAccountCleanupCompletedPort.publish(sagaId, userId, Optional.empty());
        log.info("[러닝] 탈퇴 정리 완료: 다른 종료가 먼저 끝냄 - sagaId={}, userId={}", sagaId, userId);
    }

    // 커밋 전에 알리면 다른 인스턴스가 바뀌기 전의 방을 읽는다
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
