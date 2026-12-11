package com.runiverse.running_session.application.running.command.confirmroom;

import com.runiverse.running_session.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_session.application.running.common.RoomConfirmedLagRecorder;
import com.runiverse.running_session.application.running.common.RunningScheduleProperties;
import com.runiverse.running_session.application.running.port.in.ConfirmRunningRoomUsecase;
import com.runiverse.running_session.application.running.port.out.SaveConfirmedRoomPort;
import com.runiverse.running_session.application.scheduling.port.out.ScheduleJobPort;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.RunningRoom.ConfirmedPlayer;
import com.runiverse.running_session.domain.running.room.vo.Cooldowns;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

// 방 확정을 러닝 DB에 넣는다 — inbox 기록 · 방 · 참가자 · 예약이 한 트랜잭션이다.
// 같은 방이 이미 있으면 아무것도 바꾸지 않는다(먼저 넣은 것이 이긴다, 14-1). 예약도 방을 처음 넣을 때만 건다.
// 예외는 그대로 올린다 — 리스너 쪽 오류 처리기가 잠깐 생긴 DB 문제는 다시 받고, 나머지는 보관한다
@Slf4j
@Component
@RequiredArgsConstructor
public class ConfirmRunningRoomHandler implements ConfirmRunningRoomUsecase {

    private final RecordInboxEventPort recordInboxEventPort;
    private final SaveConfirmedRoomPort saveConfirmedRoomPort;
    private final ScheduleJobPort scheduleJobPort;
    private final RunningScheduleProperties runningScheduleProperties;
    private final RoomConfirmedLagRecorder roomConfirmedLagRecorder;

    @Override
    @Transactional
    public void handle(ConfirmRunningRoomCommand command) {
        Long roomId = command.runningRoomId();

        // 1. 처음 받은 이벤트만 처리한다 — 같은 이벤트가 다시 오면(최소 한 번 전달) 여기서 끝난다
        if (!recordInboxEventPort.recordIfAbsent(command.topic(), command.eventId(), roomId.toString(),
                command.payload())) {
            log.info("[러닝] 방 확정 반영 건너뜀: 이미 처리한 이벤트 - runningRoomId={}, eventId={}",
                    roomId, command.eventId());
            return;
        }
        // 받기 지연은 처음 받은 이벤트만 잰다 — 트랜잭션이 끝나면(커밋 · 롤백) 남긴다(D-129)
        roomConfirmedLagRecorder.recordOnCompletion(command.occurredAt());

        // 2. 도메인이 확정 규칙(인원 · 중복 · 시각 순서)을 본다 — 어기면 예외로 올라가 보관된다
        RunningRoom room = RunningRoom.confirm(roomId, command.roomType(), command.startAt(),
                command.matchingClosedAt(), command.forceFinishAt(), command.targetDistance(),
                command.maxPlayerCount(),
                new Cooldowns(command.leaveCooldownSeconds(), command.earlyFinishCooldownSeconds()),
                toConfirmedPlayers(command.players()));

        // 3. 없을 때만 넣는다 — 다른 이벤트로 이미 들어온 방이면 그대로 둔다
        if (!saveConfirmedRoomPort.saveIfAbsent(room)) {
            log.warn("[러닝] 방 확정 반영 건너뜀: 이미 있는 방 - runningRoomId={}, eventId={}",
                    roomId, command.eventId());
            return;
        }

        // 4. 예약은 매칭 · 초대 방에만 건다(솔로는 예약 없음). 시각이 이미 지났어도 건다 — 실행 쪽이 바로 돌린다
        if (room.getType() != RunningRoomType.SOLO) {
            scheduleJobPort.schedule(ScheduledJobType.RUNNING_READY, roomId,
                    room.getStartAt().minus(runningScheduleProperties.readyOffset()));
            scheduleJobPort.schedule(ScheduledJobType.RUNNING_START, roomId, room.getStartAt());
            scheduleJobPort.schedule(ScheduledJobType.RUNNING_FORCE_FINISH, roomId,
                    room.getForceFinishAt().orElseThrow());
        }
        log.info("[러닝] 방 확정 반영 완료 - runningRoomId={}, roomType={}, playerCount={}",
                roomId, room.getType(), room.getPlayers().size());
    }

    private static List<ConfirmedPlayer> toConfirmedPlayers(List<ConfirmRunningRoomCommand.Player> players) {
        return players.stream()
                .map(player -> new ConfirmedPlayer(player.runningPlayerId(), player.userId(), player.nickname(),
                        player.profileImageKey(), player.weightKg()))
                .toList();
    }
}
