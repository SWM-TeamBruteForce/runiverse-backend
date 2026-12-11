package com.runiverse.running_session.application.running.command.accountcleanup;

import com.runiverse.running_session.application.running.common.RunningFinisher;
import com.runiverse.running_session.application.running.port.in.CleanUpAccountUsecase;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Optional;

// 탈퇴 정리(D-89 · D-93) — 같은 saga가 다시 와도 지금 상태로 다시 정리한다. 이미 끝난 참가는 건너뛰어 멱등이다.
// 정리 완료(14-6)는 참가를 끝내는 트랜잭션에 함께 쓴다 — 시작 전 참가는 이탈, 뛰는 참가는 끝내기 확정이다.
// 트랜잭션 경계는 단계(AccountCleanupSteps · RunningFinisher)다
@Slf4j
@Service
@RequiredArgsConstructor
public class CleanUpAccountHandler implements CleanUpAccountUsecase {

    private final AccountCleanupSteps accountCleanupSteps;
    private final RunningFinisher runningFinisher;

    @Override
    public void handle(CleanUpAccountCommand command) {
        if (!accountCleanupSteps.recordIfFirst(command)) {
            log.info("[러닝] 탈퇴 정리 건너뜀: 이미 처리한 이벤트 - sagaId={}, userId={}, eventId={}",
                    command.sagaId(), command.userId(), command.eventId());
            return;
        }
        Optional<Long> runningRoomId = accountCleanupSteps.leaveOrFindRunning(command.sagaId(), command.userId());
        if (runningRoomId.isEmpty()) {
            return;
        }
        // 뛰던 참가 — 마지막 좌표까지로 확정한다. 그 사이 다른 종료가 끝냈으면 결과 없이 완료만 보낸다
        boolean settled = runningFinisher.finishForAccountDeletion(
                runningRoomId.get(), command.userId(), command.sagaId());
        if (!settled) {
            accountCleanupSteps.completeWithoutResult(command.sagaId(), command.userId());
            return;
        }
        log.info("[러닝] 탈퇴 정리 완료: 달리던 참가 정산 - sagaId={}, userId={}, roomId={}",
                command.sagaId(), command.userId(), runningRoomId.get());
    }
}
