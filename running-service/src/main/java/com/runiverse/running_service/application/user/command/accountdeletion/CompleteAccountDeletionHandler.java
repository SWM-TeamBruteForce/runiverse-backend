package com.runiverse.running_service.application.user.command.accountdeletion;

import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_service.application.match.port.out.ExistsActiveApplicationPort;
import com.runiverse.running_service.application.running.common.ParticipantResult;
import com.runiverse.running_service.application.running.common.ParticipantResultApplier;
import com.runiverse.running_service.application.saga.port.out.LockSagaInstancePort;
import com.runiverse.running_service.application.saga.port.out.UpdateSagaInstancePort;
import com.runiverse.running_service.application.user.exception.AccountCleanupNotApplicableException;
import com.runiverse.running_service.application.user.port.in.CompleteAccountDeletionUsecase;
import com.runiverse.running_service.application.user.port.out.AccountSnapshot;
import com.runiverse.running_service.application.user.port.out.LoadAccountSnapshotPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.saga.SagaInstance;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

// 탈퇴 정리 완료(14-6)를 받아 saga 3단계를 한 트랜잭션에서 한다 — 결과 반영, 넘긴 자리가 없으면 계정 삭제 · saga 끝(D-89 · D-93).
// inbox 행도 같은 트랜잭션이라 중간에 실패하면 inbox 행도 남지 않아 다시 받았을 때 처음부터 한다
@Slf4j
@Service
@RequiredArgsConstructor
public class CompleteAccountDeletionHandler implements CompleteAccountDeletionUsecase {

    static final String SEAT_REMAINING = "넘긴 자리가 남아 있다";

    private final RecordInboxEventPort recordInboxEventPort;
    private final LockUserPort lockUserPort;
    private final LockSagaInstancePort lockSagaInstancePort;
    private final UpdateSagaInstancePort updateSagaInstancePort;
    private final ParticipantResultApplier participantResultApplier;
    private final ExistsActiveApplicationPort existsActiveApplicationPort;
    private final LoadAccountSnapshotPort loadAccountSnapshotPort;
    private final AccountRemover accountRemover;

    @Override
    @Transactional
    public void handle(CompleteAccountDeletionCommand command) {
        UserId userId = new UserId(command.userId());
        // 1. 같은 이벤트가 다시 오면(최소 한 번 전달) 여기서 끝난다. 다시 보낸 요청의 완료는 새 이벤트다
        if (!recordInboxEventPort.recordIfAbsent(command.topic(), command.eventId(),
                userId.value().toString(), command.summary())) {
            log.info("[회원] 탈퇴 정리 완료 건너뜀: 이미 처리한 이벤트 - userId={}, sagaId={}, eventId={}",
                    userId.value(), command.sagaId(), command.eventId());
            return;
        }
        // 2. 사용자 → saga 순서로 잠근다. 사용자 잠금은 기기 등록 · 탈퇴 접수와 줄 세우고,
        //    saga 잠금은 다시 보내기(주기 작업)와 줄 세운다
        lockUserPort.lock(userId);
        SagaInstance saga = lockSagaInstancePort.lockById(command.sagaId())
                .orElseThrow(() -> notApplicable("saga가 없다", command));
        if (!saga.isAccountDeletionOf(userId)) {
            throw notApplicable("그 사용자의 탈퇴 saga가 아니다 - sagaType=" + saga.getType(), command);
        }
        // 3. 앞선 완료가 이미 끝냈다 — 다시 보낸 요청의 완료가 늦게 왔다. 결과는 정산한 요청의 완료에만 실린다(D-93)
        if (!saga.getState().isPending()) {
            log.info("[회원] 탈퇴 정리 완료 건너뜀: 이미 끝난 saga - userId={}, sagaId={}",
                    userId.value(), command.sagaId());
            return;
        }
        // 4. 결과는 참가자 결과(14-3)와 같은 코드로 적는다 — 사용자가 아직 있어 평균 페이스 · 초대 · 채팅까지 적힌다
        command.result().ifPresent(result -> applyResult(result, userId, command));
        // 5. 넘긴 자리가 남았으면 지우지 않는다 — 결과가 결과 토픽으로 오는 중이거나, 세션이 방 확정보다 정리 요청을 먼저 받았다.
        //    다시 보내기가 같은 saga로 다시 요청한다(D-93)
        if (existsActiveApplicationPort.existsActive(userId)) {
            saga.defer(SEAT_REMAINING);
            updateSagaInstancePort.update(saga);
            log.info("[회원] 탈퇴 삭제 미룸: 넘긴 자리가 남음 - userId={}, sagaId={}",
                    userId.value(), command.sagaId());
            return;
        }
        // 6. 계정을 지우고 saga를 끝낸다 — 한 트랜잭션이라 '지웠는데 처리 중'이나 '끝났는데 계정 있음'이 없다
        AccountSnapshot snapshot = loadAccountSnapshotPort.loadAccountSnapshot(userId)
                .orElseThrow(() -> notApplicable("처리 중인 saga의 계정이 없다", command));
        accountRemover.remove(snapshot);
        saga.complete();
        updateSagaInstancePort.update(saga);
        log.info("[회원] 탈퇴 완료 - userId={}, sagaId={}", userId.value(), command.sagaId());
    }

    // 결과의 주인은 봉투의 사용자다 — 매퍼가 봉투 user_id로 결과를 만들었다
    private void applyResult(ParticipantResult result, UserId userId, CompleteAccountDeletionCommand command) {
        if (!result.userId().equals(userId)) {
            throw notApplicable("결과의 사용자가 다르다", command);
        }
        participantResultApplier.apply(result);
    }

    private static AccountCleanupNotApplicableException notApplicable(String reason,
                                                                      CompleteAccountDeletionCommand command) {
        return new AccountCleanupNotApplicableException(reason + " - userId=" + command.userId()
                + ", sagaId=" + command.sagaId());
    }
}
