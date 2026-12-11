package com.runiverse.running_session.application.running.command.changeprofile;

import com.runiverse.running_session.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_session.application.running.port.in.ChangePlayerProfileUsecase;
import com.runiverse.running_session.application.running.port.out.LoadRoomsOfActivePlayerPort;
import com.runiverse.running_session.application.running.port.out.UpdatePlayerProfilePort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.PlayerProfile;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

// 사용자 변경을 진행 중 참가의 프로필 사본에 반영한다 — inbox 기록과 변경이 한 트랜잭션이다.
// 지금 확정된 방에 있지 않으면 아무것도 하지 않는다(사본은 참가가 끝나면 비운다, D-97).
// 탈퇴 끝(deleted)은 M2에서 기록만 한다 — 그 사용자의 소켓을 닫는 일은 WS가 들어오는 M3에서 붙는다
@Slf4j
@Component
@RequiredArgsConstructor
public class ChangePlayerProfileHandler implements ChangePlayerProfileUsecase {

    private final RecordInboxEventPort recordInboxEventPort;
    private final LoadRoomsOfActivePlayerPort loadRoomsOfActivePlayerPort;
    private final UpdatePlayerProfilePort updatePlayerProfilePort;

    @Override
    @Transactional
    public void handle(ChangePlayerProfileCommand command) {
        // 1. 처음 받은 이벤트만 처리한다
        if (!recordInboxEventPort.recordIfAbsent(command.topic(), command.eventId(), command.userId().toString(),
                command.payload())) {
            log.info("[러닝] 프로필 사본 반영 건너뜀: 이미 처리한 이벤트 - userId={}, eventId={}",
                    command.userId(), command.eventId());
            return;
        }
        if (command.deleted()) {
            log.info("[러닝] 프로필 사본 반영 건너뜀: 탈퇴한 사용자 - userId={}, eventId={}",
                    command.userId(), command.eventId());
            return;
        }

        // 2. 진행 중 참가가 있는 방만 고친다 — 없으면 끝이다
        UserId userId = new UserId(command.userId());
        PlayerProfile profile = new PlayerProfile(command.nickname(), command.profileImageKey());
        List<RunningRoom> rooms = loadRoomsOfActivePlayerPort.loadForUpdate(userId);
        for (RunningRoom room : rooms) {
            RoomPlayer changed = room.changePlayerProfile(userId, profile);
            updatePlayerProfilePort.updateProfile(changed);
        }
        log.info("[러닝] 프로필 사본 반영 완료 - userId={}, roomCount={}", command.userId(), rooms.size());
    }
}
