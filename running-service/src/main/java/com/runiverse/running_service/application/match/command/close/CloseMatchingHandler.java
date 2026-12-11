package com.runiverse.running_service.application.match.command.close;

import com.runiverse.running_service.application.common.port.out.CancelScheduledJobsPort;
import com.runiverse.running_service.application.match.common.MatchPushRequester;
import com.runiverse.running_service.application.match.common.MatchRoomChangedEvent;
import com.runiverse.running_service.application.match.common.RoomInfoAssembler;
import com.runiverse.running_service.application.match.port.in.CloseMatchingUsecase;
import com.runiverse.running_service.application.match.port.out.LockMatchRoomPort;
import com.runiverse.running_service.application.match.port.out.MatchStreamEvent;
import com.runiverse.running_service.application.match.port.out.RoomInfo;
import com.runiverse.running_service.application.match.port.out.UpdateMatchRoomPort;
import com.runiverse.running_service.application.running.common.RoomConfirmedPublisher;
import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

// 모집 마감 — MATCHING 방을 인원과 무관하게 MATCHED로 굳힌다.
// 1인도 확정이라 인원을 보지 않고, 참가자 status는 건드리지 않는다 —
// JOINED→RUNNING은 각자의 RUNNING_START가 올린다
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class CloseMatchingHandler implements CloseMatchingUsecase {

    // 러닝을 돌리는 쪽이 갖는 예약 — 세션이 맡은 방은 세션이 같은 셋을 자기 표에 건다
    private static final Set<ScheduledJobType> RUNNING_JOBS = Set.of(ScheduledJobType.RUNNING_READY,
            ScheduledJobType.RUNNING_START, ScheduledJobType.RUNNING_FORCE_FINISH);

    private final LockMatchRoomPort lockMatchRoomPort;
    private final UpdateMatchRoomPort updateMatchRoomPort;
    private final RoomInfoAssembler roomInfoAssembler;
    private final MatchPushRequester matchPushRequester;
    private final ApplicationEventPublisher eventPublisher;
    private final RoomConfirmedPublisher roomConfirmedPublisher;
    private final LoadRunningEnginePort loadRunningEnginePort;
    private final CancelScheduledJobsPort cancelScheduledJobsPort;

    @Override
    public void handle(CloseMatchingCommand command) {
        RunningRoomId roomId = new RunningRoomId(command.runningRoomId());
        // 신청 배정이 같은 방을 놓고 경합한다 — 확정과 합류 중 하나만 이겨야 한다.
        // 확정이 먼저면 배정은 canJoin()에서 막혀 다음 후보로 넘어간다
        Optional<RunningRoom> locked = lockMatchRoomPort.lockById(roomId);
        if (locked.isEmpty()) {
            // 예약은 남았는데 방이 사라진 경우 — 예약을 소비한 것으로 보고 조용히 끝낸다
            log.warn("[매칭] 모집 마감 건너뜀: 방 없음 - roomId={}", roomId.value());
            return;
        }
        RunningRoom room = locked.get();
        // 예약은 인스턴스 여럿이 들고 있고 재시도도 있어 두 번 깰 수 있다.
        // closeMatching()은 MATCHING이 아니면 던지므로 이 재확인이 곧 멱등성이고,
        // 사용자가 전원 취소해 CANCELLED가 된 방도 여기서 걸러진다
        if (room.getStatus() != RunningRoomStatus.MATCHING) {
            return;
        }
        room.closeMatching();
        updateMatchRoomPort.update(room);
        // 누가 이 방을 돌릴지는 마감하는 이 순간 엔진 스위치를 한 번만 보고 정한다(D-99) — 만들 때 정하면
        // 전환 전에 만든 방이 전환 뒤에 마감될 때 두 엔진이 같은 방을 돈다.
        // 세션이면 확정과 같은 트랜잭션에 아웃박스를 쓴다 — 마감이 롤백되면 세션에도 가지 않는다
        // 방을 만들 때 건 러닝 예약 셋도 여기서 거둔다(D-135) — 두면 메인이 같은 방을 시작 · 노쇼 처리한다.
        // 확정을 못 쓴 방은 세션이 모르므로 그대로 두어 강제 종료가 정리한다. 옛 엔진이면 예약이 그대로 돈다
        if (loadRunningEnginePort.load().isSession() && roomConfirmedPublisher.publish(room)) {
            cancelScheduledJobsPort.cancel(RUNNING_JOBS, roomId.value(), LocalDateTime.now());
        }
        // 빈 방은 leave()가 이미 CANCELLED로 닫아 여기 오지 않지만,
        // 받을 사람이 없으면 쏘지 않는 규칙은 취소 핸들러와 맞춘다
        if (room.getPlayerCount().current() > 0) {
            RoomInfo roomInfo = roomInfoAssembler.assemble(room);
            // 매칭 방은 확정된 그 순간에만 CONFIRMED를 쓴다 — 재연결 스냅샷은 ENTRANCE라 확정 연출이 반복되지 않는다.
            // 초대 방의 마감은 "더 이상 초대받지 않는다"일 뿐 매칭 성사가 아니라 갱신(MATCHED, 빈 현황)으로만 알린다
            MatchStreamEvent event = room.getType() == RunningRoomType.INVITE
                    ? MatchStreamEvent.updated(roomInfo)
                    : MatchStreamEvent.confirmed(roomInfo);
            eventPublisher.publishEvent(new MatchRoomChangedEvent(event));
            if (room.getType() == RunningRoomType.MATCH) {
                matchPushRequester.matchConfirmed(room);
            }
        }
    }
}
