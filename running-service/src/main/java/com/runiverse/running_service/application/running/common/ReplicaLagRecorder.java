package com.runiverse.running_service.application.running.common;

import com.runiverse.running_service.application.running.port.out.RecordReplicaMetricPort;
import com.runiverse.running_service.application.running.port.out.ReplicaEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;

// 결과 반영의 지연을 트랜잭션이 끝난 뒤에 남긴다 — 사본이 보이는 때는 커밋 뒤라서다
@Component
@RequiredArgsConstructor
public class ReplicaLagRecorder {

    private final RecordReplicaMetricPort recordReplicaMetricPort;

    // occurredAt이 없으면(Kafka 레코드 시각이 없는 메시지) 잴 기준이 없어 남기지 않는다
    public void recordOnCompletion(ReplicaEvent event, Instant occurredAt) {
        if (occurredAt == null) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            recordReplicaMetricPort.applied(event, occurredAt, Instant.now(), true);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                recordReplicaMetricPort.applied(event, occurredAt, Instant.now(), status == STATUS_COMMITTED);
            }
        });
    }
}
