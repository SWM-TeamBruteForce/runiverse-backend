package com.runiverse.running_service.application.running.command.result;

import com.runiverse.running_service.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_service.application.running.common.ParticipantResult;
import com.runiverse.running_service.application.running.common.ParticipantResultApplier;
import com.runiverse.running_service.application.running.common.ReplicaLagRecorder;
import com.runiverse.running_service.application.running.port.in.ApplyParticipantResultUsecase;
import com.runiverse.running_service.application.running.port.out.ReplicaEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// inbox 봉투 — 처음 받은 결과만 반영 서비스에 넘긴다. inbox 행과 사본이 한 트랜잭션이라
// 반영이 실패하면 inbox 행도 남지 않아 다시 받았을 때 처리된다(쓸 수 없는 결과는 오류 처리기가 보관한다)
@Slf4j
@Component
@RequiredArgsConstructor
public class ApplyParticipantResultHandler implements ApplyParticipantResultUsecase {

    private final RecordInboxEventPort recordInboxEventPort;
    private final ParticipantResultApplier participantResultApplier;
    private final ReplicaLagRecorder replicaLagRecorder;

    @Override
    @Transactional
    public void handle(ApplyParticipantResultCommand command) {
        ParticipantResult result = command.result();
        // 1. 같은 이벤트가 다시 오면(최소 한 번 전달) 여기서 끝난다. 새 id로 다시 온 같은 결과는 반영 서비스가 거른다
        if (!recordInboxEventPort.recordIfAbsent(command.topic(), command.eventId(),
                String.valueOf(result.runningRoomId().value()), command.summary())) {
            log.info("[러닝] 결과 반영 건너뜀: 이미 처리한 이벤트 - roomId={}, userId={}, eventId={}",
                    result.runningRoomId().value(), result.userId().value(), command.eventId());
            return;
        }
        // 2. 반영 지연은 트랜잭션이 끝난 뒤 남긴다 — 반영이 실패해 롤백되면 실패로 센다
        replicaLagRecorder.recordOnCompletion(ReplicaEvent.PARTICIPANT_RESULT, command.occurredAt());
        participantResultApplier.apply(result);
    }
}
