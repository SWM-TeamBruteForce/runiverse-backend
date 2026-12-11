package com.runiverse.running_service.application.match.common;

import com.runiverse.running_service.application.match.command.stream.MatchStreamCloseRequestedEvent;
import com.runiverse.running_service.application.match.port.out.LoadMatchPlayersPort;
import com.runiverse.running_service.application.match.port.out.LoadMatchRoomPort;
import com.runiverse.running_service.application.match.port.out.LockMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.LockMatchRoomPort;
import com.runiverse.running_service.application.match.port.out.MatchStreamEvent;
import com.runiverse.running_service.application.match.port.out.UpdateMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.UpdateMatchRoomPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.metric.vo.Pace;
import com.runiverse.running_service.domain.running.player.RunningPlayer;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

// 세션 엔진 탈퇴 접수(D-125)에서 메인 몫의 신청을 정리한다 — 모집 중(MATCHING) 방은 아직 메인 것이라 여기서 나간다.
// 확정된 방은 세션이 맡아 정리 요청(14-5)으로 정리하므로 건드리지 않는다(매칭 취소와 같은 기준).
// 옛 엔진의 탈퇴 정산(SettleRunningForAccountDeletionHandler)과 나가는 방식은 같다 — 그쪽은 M8에 지워지고 이것이 남는다.
// 부르는 트랜잭션(DeleteAccountHandler) 안에서 돈다
@Component
@RequiredArgsConstructor
public class AccountDeletionMatchLeaver {

    // 인원이 1이면 안 나타나도 곤란해지는 상대가 없다 — 매칭 취소의 제재 기준과 같다
    private static final int PENALTY_MIN_PLAYER_COUNT = 2;

    private final LockMatchApplicationPort lockMatchApplicationPort;
    private final LoadMatchRoomPort loadMatchRoomPort;
    private final LockMatchRoomPort lockMatchRoomPort;
    private final LoadMatchPlayersPort loadMatchPlayersPort;
    private final UpdateMatchApplicationPort updateMatchApplicationPort;
    private final UpdateMatchRoomPort updateMatchRoomPort;
    private final MatchProperties matchProperties;
    private final RoomInfoAssembler roomInfoAssembler;
    private final RoomChatPresenceWriter roomChatPresenceWriter;
    private final ApplicationEventPublisher eventPublisher;

    public void leaveIfMatching(UserId userId) {
        // 매칭 스트림은 커밋 뒤에 닫는다 — 여기서 닫으면 접수가 롤백돼도 되살릴 수 없다
        eventPublisher.publishEvent(new MatchStreamCloseRequestedEvent(userId));
        // 활성 신청이 없으면 나갈 방이 없다 — 탈퇴자 대부분이 여기서 끝난다
        RunningPlayer player = lockMatchApplicationPort.lockActive(userId).orElse(null);
        if (player == null) {
            return;
        }
        // "방 미배정" 상태는 없다 — 비어 있으면 데이터 사고라 드러낸다
        RunningRoomId roomId = loadMatchRoomPort.findAssignedRoom(userId)
                .orElseThrow(() -> new IllegalStateException(
                        "활성 신청에 배정된 방이 없다 — userId=" + userId.value()));
        // 인원이 함께 줄어드니 잠그고 읽는다. 매칭 취소와 같은 순서다
        RunningRoom room = lockMatchRoomPort.lockById(roomId)
                .orElseThrow(() -> new IllegalStateException(
                        "배정된 방을 찾을 수 없다 — runningRoomId=" + roomId.value()));
        if (room.getStatus() != RunningRoomStatus.MATCHING) {
            return;
        }
        // 일반 취소처럼 닫는다 — 신청은 지우지 않고 통계로 남긴다.
        // 사유도 취소와 같게 남기지만 쿨다운은 걸지 않는다 — 막을 다음 신청이 없다
        LocalDateTime now = LocalDateTime.now();
        player.leave(isCancelPenalty(room, now), now);
        updateMatchApplicationPort.update(player);
        // 평균은 남은 참가자로 다시 내고 인원을 줄인다. 0이 되면 방이 CANCELLED로 닫힌다
        room.recalculateAvgPace(pacesAfterLeave(roomId, userId));
        room.leave(userId, now);
        updateMatchRoomPort.update(room);
        // 나간 줄은 계정이 지워진 뒤 탈퇴한 사용자로 보인다
        roomChatPresenceWriter.left(room, userId);
        // 남은 참가자에게 알린다. 인원이 0이면 받을 사람이 없다
        if (room.getPlayerCount().current() > 0) {
            eventPublisher.publishEvent(new MatchRoomChangedEvent(
                    MatchStreamEvent.updated(roomInfoAssembler.assemble(room))));
        }
    }

    // 나가는 사람의 세션은 아직 저장 전이라 조회에 잡힌다 — 기존 참가자에서 나가는 사람을 빼고 계산한다
    private List<Pace> pacesAfterLeave(RunningRoomId roomId, UserId leaver) {
        return loadMatchPlayersPort.loadPlayers(roomId).stream()
                .filter(player -> !player.userId().equals(leaver.value()))
                .map(player -> new Pace(player.avgPaceSecondsPerKm()))
                .toList();
    }

    // 매칭 취소(CancelMatchHandler)와 같은 기준이다 — 마감이 지난 2인 이상 매칭 방을 깨면 제재 대상이다
    private boolean isCancelPenalty(RunningRoom room, LocalDateTime now) {
        return room.getType() == RunningRoomType.MATCH
                && !now.isBefore(room.getStartAt().minus(matchProperties.closeOffset()))
                && room.getPlayerCount().current() >= PENALTY_MIN_PLAYER_COUNT;
    }
}
