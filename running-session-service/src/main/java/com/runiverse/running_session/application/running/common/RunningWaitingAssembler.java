package com.runiverse.running_session.application.running.common;

import com.runiverse.running_session.application.running.port.out.GenerateViewUrlPort;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;
import com.runiverse.running_session.domain.running.metric.vo.Distance;
import com.runiverse.running_session.domain.running.player.vo.PlayerProfile;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

// 대기 화면 목록 — 대기 입장 ack(RUNNING_WAITING)와 멤버 변화(RUNNING_MEMBERS_UPDATED)가 같은 모양을 쓴다.
// 끝나지 않은 참가자 전원(본인 포함)이고, 나간 사람은 빠진다
@Component
@RequiredArgsConstructor
public class RunningWaitingAssembler {

    private final GenerateViewUrlPort generateViewUrlPort;

    public GetRunningWaitingResult assemble(RunningRoom room) {
        List<GetRunningWaitingResult.Player> players = room.getPlayers().stream()
                .filter(RoomPlayer::isActive)
                .map(this::toPlayer)
                .toList();
        return new GetRunningWaitingResult(
                room.getRunningRoomId().value(),
                room.getStartAt(),
                room.getTargetDistance().map(Distance::meters).orElse(null),
                players);
    }

    private GetRunningWaitingResult.Player toPlayer(RoomPlayer player) {
        PlayerProfile profile = player.getProfile().orElseThrow();
        return new GetRunningWaitingResult.Player(
                player.getUserId().value(),
                profile.nickname(),
                // 사진이 없으면 주소도 없다
                profile.getProfileImageKey().map(generateViewUrlPort::generate).orElse(null));
    }
}
