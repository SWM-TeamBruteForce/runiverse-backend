package com.runiverse.running_service.unit_test.running.application;

import com.runiverse.running_service.application.running.common.ReplicaLagRecorder;
import com.runiverse.running_service.application.running.port.out.RecordReplicaMetricPort;
import com.runiverse.running_service.application.running.port.out.ReplicaEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("결과 반영 지연 기록기 단위 테스트")
class ReplicaLagRecorderTest {

    private static final Instant OCCURRED_AT = Instant.parse("2026-12-01T12:42:10Z");

    @Mock
    private RecordReplicaMetricPort recordReplicaMetricPort;

    @InjectMocks
    private ReplicaLagRecorder recorder;

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("트랜잭션 안이면 끝나기 전에는 남기지 않고, 커밋되면 성공으로 남긴다")
    void recordsSuccessAfterCommit() {
        // given
        TransactionSynchronizationManager.initSynchronization();
        recorder.recordOnCompletion(ReplicaEvent.PARTICIPANT_RESULT, OCCURRED_AT);
        verifyNoInteractions(recordReplicaMetricPort);

        // when
        complete(TransactionSynchronization.STATUS_COMMITTED);

        // then
        verify(recordReplicaMetricPort).applied(eq(ReplicaEvent.PARTICIPANT_RESULT), eq(OCCURRED_AT), any(), eq(true));
    }

    @Test
    @DisplayName("롤백되면 실패로 남긴다 — 다시 받거나 보관된다")
    void recordsFailureAfterRollback() {
        // given
        TransactionSynchronizationManager.initSynchronization();
        recorder.recordOnCompletion(ReplicaEvent.ROOM_COMBOS, OCCURRED_AT);

        // when
        complete(TransactionSynchronization.STATUS_ROLLED_BACK);

        // then
        verify(recordReplicaMetricPort).applied(eq(ReplicaEvent.ROOM_COMBOS), eq(OCCURRED_AT), any(), eq(false));
    }

    @Test
    @DisplayName("트랜잭션 밖이면 바로 성공으로 남긴다")
    void recordsImmediatelyWithoutTransaction() {
        // when
        recorder.recordOnCompletion(ReplicaEvent.PARTICIPANT_RESULT, OCCURRED_AT);

        // then
        verify(recordReplicaMetricPort).applied(eq(ReplicaEvent.PARTICIPANT_RESULT), eq(OCCURRED_AT), any(), eq(true));
    }

    @Test
    @DisplayName("레코드 시각이 없으면 잴 기준이 없어 남기지 않는다")
    void skipsWithoutOccurredAt() {
        // given
        TransactionSynchronizationManager.initSynchronization();

        // when
        recorder.recordOnCompletion(ReplicaEvent.PARTICIPANT_RESULT, null);

        // then
        assertThat(TransactionSynchronizationManager.getSynchronizations()).isEmpty();
        verifyNoInteractions(recordReplicaMetricPort);
    }

    private static void complete(int status) {
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(status));
    }
}
