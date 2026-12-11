package com.runiverse.running_session.application.running.common;

import com.runiverse.running_session.application.running.port.out.RecordRoomConfirmedMetricPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;

// 방 확정 받기 지연을 트랜잭션이 끝난 뒤에 남긴다 — 방이 세션에 보이는 때는 커밋 뒤라서다(메인 ReplicaLagRecorder와 같은 모양)
@Component
@RequiredArgsConstructor
public class RoomConfirmedLagRecorder {

    private final RecordRoomConfirmedMetricPort recordRoomConfirmedMetricPort;

    // occurredAt이 없으면(레코드 시각이 없는 메시지) 잴 기준이 없어 남기지 않는다
    public void recordOnCompletion(Instant occurredAt) {
        if (occurredAt == null) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            recordRoomConfirmedMetricPort.confirmed(occurredAt, Instant.now(), true);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                recordRoomConfirmedMetricPort.confirmed(occurredAt, Instant.now(), status == STATUS_COMMITTED);
            }
        });
    }
}
