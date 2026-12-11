package com.runiverse.running_service.application.running.common;

import com.runiverse.running_service.application.common.port.out.LoadPlayerProfilesPort;
import com.runiverse.running_service.application.common.port.out.PlayerProfile;
import com.runiverse.running_service.application.match.common.InviteProperties;
import com.runiverse.running_service.application.match.common.MatchProperties;
import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.runiverse.running_service.application.running.port.out.LoadUserWeightPort;
import com.runiverse.running_service.application.running.port.out.PublishRoomConfirmedPort;
import com.runiverse.running_service.application.running.port.out.RoomConfirmed;
import com.runiverse.running_service.domain.running.metric.vo.Distance;
import com.runiverse.running_service.domain.running.room.RoomSession;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

// 방이 확정되는 트랜잭션(모집 마감 · 혼자 달리기 방 생성)에서 세션에 넘길 내용을 모아 아웃박스에 쓴다.
// 엔진 스위치가 SESSION일 때만 쓴다(D-102) — LEGACY면 세션이 나중에 켜져도 쌓인 확정을 소비할 일이 없다
@Slf4j
@Component
@RequiredArgsConstructor
public class RoomConfirmedPublisher {

    private final LoadRunningEnginePort loadRunningEnginePort;
    private final LoadUserWeightPort loadUserWeightPort;
    private final LoadPlayerProfilesPort loadPlayerProfilesPort;
    private final PublishRoomConfirmedPort publishRoomConfirmedPort;
    private final MatchProperties matchProperties;
    private final InviteProperties inviteProperties;
    private final RunningFinishProperties runningFinishProperties;

    // 방은 저장이 끝나 번호가 있는 상태로 받는다
    public void publishIfSession(RunningRoom room) {
        if (loadRunningEnginePort.load().isSession()) {
            publish(room);
        }
    }

    // 스위치를 이미 본 쪽이 부른다 — 모집 마감은 같은 값으로 예약까지 가르므로 다시 읽지 않는다(D-99).
    // 썼으면 true — 못 쓴 방은 세션이 모르므로 부르는 쪽이 메인 예약을 남긴다(D-135)
    public boolean publish(RunningRoom room) {
        RunningRoomId roomId = room.getRunningRoomId().orElseThrow();
        List<RoomConfirmed.Player> players = players(roomId, room);
        if (players.isEmpty()) {
            // 확정 순간 방에 남은 사람을 하나도 못 실었다 — 세션은 이 방을 모르게 되므로 사람이 봐야 한다
            log.error("[러닝] 방 확정 전송 건너뜀: 실을 참가자 없음 - roomId={}", roomId.value());
            return false;
        }
        boolean solo = room.getType() == RunningRoomType.SOLO;
        LocalDateTime startAt = room.getStartAt();
        publishRoomConfirmedPort.publishConfirmed(new RoomConfirmed(
                roomId,
                room.getType(),
                startAt,
                solo ? null : startAt.minus(closeOffset(room.getType())),
                solo ? null : startAt.plus(matchProperties.forceFinishOffset()),
                room.getTargetDistance().map(Distance::meters).orElse(null),
                room.getPlayerCount().max(),
                matchProperties.cooldown(),
                runningFinishProperties.cooldown(),
                players));
        return true;
    }

    // 확정 순간 방에 남은 사람(connected)만 싣는다. 몸무게·프로필을 못 읽은 사람은 빼고 ERROR로 남긴다 —
    // 방 확정 자체를 실패시키면 방이 MATCHING에 묶인다. 탈퇴는 러닝·매칭을 정리한 뒤 사용자를 지우므로 실제로는 오지 않는다
    private List<RoomConfirmed.Player> players(RunningRoomId roomId, RunningRoom room) {
        List<RoomSession> sessions = room.getSessions().stream()
                .filter(RoomSession::isConnected)
                .toList();
        Map<UUID, PlayerProfile> profiles = loadPlayerProfilesPort.loadProfiles(
                sessions.stream().map(session -> session.getUserId().value()).toList());
        List<RoomConfirmed.Player> players = new ArrayList<>();
        for (RoomSession session : sessions) {
            UUID userId = session.getUserId().value();
            PlayerProfile profile = profiles.get(userId);
            Optional<BigDecimal> weightKg = loadUserWeightPort.loadWeightKg(session.getUserId());
            // 확정은 스케줄러 · 혼자 달리기 요청 양쪽에서 불려 MDC userId와 겹치지 않게 targetUserId로 쓴다
            if (profile == null || weightKg.isEmpty()) {
                log.error("[러닝] 방 확정 참가자 빠짐: {} - roomId={}, targetUserId={}",
                        profile == null ? "프로필 없음" : "몸무게 없음", roomId.value(), userId);
                continue;
            }
            players.add(new RoomConfirmed.Player(session.getUserId(), session.getRunningPlayerId(),
                    weightKg.get(), profile.nickname(), profile.profileImageKey()));
        }
        return players;
    }

    private Duration closeOffset(RunningRoomType type) {
        return type == RunningRoomType.INVITE ? inviteProperties.closeOffset() : matchProperties.closeOffset();
    }
}
