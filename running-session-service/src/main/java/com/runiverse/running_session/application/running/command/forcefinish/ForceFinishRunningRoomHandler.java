package com.runiverse.running_session.application.running.command.forcefinish;

import com.runiverse.running_session.application.running.port.in.ForceFinishRunningRoomUsecase;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

// 강제 종료 시각 — 그때까지 닫히지 않은 방을 서버가 닫는다. 예약은 '알람'이다(D-83, 메인과 같다).
// 잠금 없이 보고 고칠 것이 있을 때만 잠근다 → 뛰던 사람이 남았으면 다시 깨 달라고 답하고 러너마다 워커에 넘긴다.
// 예약 실행기(또는 리스너)의 트랜잭션이 있으면 합류하고, 혼자 달리기 청소기처럼 없으면 방마다 새로 연다 —
// 잠금 없는 조회도 트랜잭션 안이어야 한다(참가자를 스트림으로 읽어 트랜잭션 밖이면 결과 집합이 닫힌다).
// 혼자 달리기는 강제 종료 시각이 없어 다시 걸기 상한이 시작 + 7시간이다 — 청소기는 돌려준 시각을 쓰지 않는다
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ForceFinishRunningRoomHandler implements ForceFinishRunningRoomUsecase {

    private final LoadRunningRoomPort loadRunningRoomPort;
    private final ForceFinishSteps forceFinishSteps;
    private final ForceFinishRunnerDispatcher forceFinishRunnerDispatcher;
    private final ForceFinishProperties forceFinishProperties;

    @Override
    public Optional<LocalDateTime> handle(ForceFinishRunningRoomCommand command) {
        RunningRoomId roomId = new RunningRoomId(command.runningRoomId());
        // 1. 잠금 없이 본다 — 상태는 앞으로만 가서(JOINED → RUNNING → 끝남, STARTED → 닫힘)
        //    틀려도 '남았다고 봤는데 방금 끝남'뿐이고, 그 결과는 헛워커 하나와 알람 한 번이다
        Optional<RunningRoom> loaded = loadRunningRoomPort.loadById(roomId);
        if (loaded.isEmpty()) {
            log.error("[러닝] 강제 종료 건너뜀: 방 없음 - roomId={}", roomId.value());
            return Optional.empty();
        }
        RunningRoom room = loaded.get();
        List<UserId> runners = room.runners();
        // 2. 고칠 것이 있을 때만 잠근다 — 노쇼가 남았거나, 방이 열려 있는데 뛰는 사람이 없다
        boolean needsSettle = room.hasNoShow() || (runners.isEmpty() && !room.getStatus().isTerminal());
        if (needsSettle) {
            runners = forceFinishSteps.settle(roomId);
        }
        // 3. 모두 끝났다 — 예약을 완료로 적는다
        if (runners.isEmpty()) {
            return Optional.empty();
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime giveUpAt = room.getForceFinishAt().orElse(room.getStartAt())
                .plus(forceFinishProperties.retryWindow());
        if (now.isAfter(giveUpAt)) {
            // 다시 걸기 기간이 지났다 — 더 걸지 않는다. 다만 이번 한 번은 넘긴다: 서버가 모두 오래 내려가 있다
            // 켜졌으면 이 알람이 처음이라 아무도 끝내 보지 않았다. 넘기지 않으면 러너는 직접 끝낼 때까지 RUNNING이다
            log.warn("[러닝] 강제 종료 마지막 시도 시작: 다시 걸기 기간 초과 - roomId={}, remainingRunnerCount={}",
                    roomId.value(), runners.size());
            forceFinishRunnerDispatcher.dispatchLastAttemptAfterCommit(roomId.value(), runners);
            return Optional.empty();
        }
        // 4. 뛰는 사람이 남았다 — 먼저 다시 걸고(커밋되는 반환값), 커밋 뒤 러너마다 워커로 넘긴다.
        //    마지막 러너의 확정이 방을 닫고, 다음 알람이 다 끝난 것을 보고 완료로 적는다
        forceFinishRunnerDispatcher.dispatchAfterCommit(roomId.value(), runners);
        return Optional.of(now.plus(forceFinishProperties.retryInterval()));
    }
}
