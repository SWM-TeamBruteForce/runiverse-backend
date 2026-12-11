package com.runiverse.running_service.unit_test.user.application;

import ch.qos.logback.classic.Level;
import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.saga.port.out.CountStalledSagaInstancesPort;
import com.runiverse.running_service.application.saga.port.out.LoadDueSagaInstancesPort;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountCleanupResender;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountCleanupRetryProperties;
import com.runiverse.running_service.application.user.command.accountdeletion.ResendAccountCleanupHandler;
import com.runiverse.running_service.application.user.port.out.RecordAccountDeletionMetricPort;
import com.runiverse.running_service.domain.saga.SagaInstance;
import com.runiverse.running_service.domain.saga.vo.SagaState;
import com.runiverse.running_service.domain.saga.vo.SagaType;
import com.runiverse.running_service.support.LogCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 정리 다시 요청 단위 테스트")
class ResendAccountCleanupHandlerTest {

    private static final Duration STALLED_AFTER = Duration.ofHours(1);

    @Mock
    private LoadDueSagaInstancesPort loadDueSagaInstancesPort;
    @Mock
    private CountStalledSagaInstancesPort countStalledSagaInstancesPort;
    @Mock
    private AccountCleanupResender accountCleanupResender;
    @Mock
    private RecordAccountDeletionMetricPort recordAccountDeletionMetricPort;

    private ResendAccountCleanupHandler handler;

    @BeforeEach
    void setUp() {
        handler = new ResendAccountCleanupHandler(loadDueSagaInstancesPort, countStalledSagaInstancesPort,
                accountCleanupResender, recordAccountDeletionMetricPort,
                new AccountCleanupRetryProperties(Duration.ofMinutes(1), Duration.ofMinutes(30), STALLED_AFTER));
    }

    @Test
    @DisplayName("다시 보낼 saga마다 그 사용자로 한 건씩 보낸다 — 같은 시각을 넘긴다")
    void resendsEachDueSaga() {
        // given
        SagaInstance first = pending();
        SagaInstance second = pending();
        given(loadDueSagaInstancesPort.loadDueAccountDeletions(any(), eq(100))).willReturn(List.of(first, second));

        // when
        handler.resendDue();

        // then
        ArgumentCaptor<LocalDateTime> now = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(loadDueSagaInstancesPort).loadDueAccountDeletions(now.capture(), anyInt());
        verify(accountCleanupResender).resend(first.getSagaId(), first.accountDeletionUserId(), now.getValue());
        verify(accountCleanupResender).resend(second.getSagaId(), second.accountDeletionUserId(), now.getValue());
    }

    @Test
    @DisplayName("한 건이 실패해도 나머지를 보내고 실패는 [회원] ERROR로 남긴다")
    void continuesAfterFailure() {
        // given
        SagaInstance failing = pending();
        SagaInstance next = pending();
        given(loadDueSagaInstancesPort.loadDueAccountDeletions(any(), anyInt())).willReturn(List.of(failing, next));
        when(accountCleanupResender.resend(eq(failing.getSagaId()), any(), any()))
                .thenThrow(new IllegalStateException("Kafka 아웃박스 쓰기 실패"));
        LogCapture log = LogCapture.of(ResendAccountCleanupHandler.class);

        try {
            // when
            handler.resendDue();

            // then
            verify(accountCleanupResender).resend(eq(next.getSagaId()), any(), any());
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[회원] 탈퇴 정리 다시 요청 실패 - sagaId=" + failing.getSagaId());
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("접수 뒤 기준 시간이 지나도 끝나지 않은 탈퇴 수를 지표로 남기고, 있으면 WARN을 남긴다")
    void recordsStalledCount() {
        // given
        given(loadDueSagaInstancesPort.loadDueAccountDeletions(any(), anyInt())).willReturn(List.of());
        given(countStalledSagaInstancesPort.countAccountDeletionsCreatedBefore(any())).willReturn(2L);
        LogCapture log = LogCapture.of(ResendAccountCleanupHandler.class);

        try {
            // when
            handler.resendDue();

            // then -> 기준 시각은 지금에서 기준 시간을 뺀 것이다
            ArgumentCaptor<LocalDateTime> now = ArgumentCaptor.forClass(LocalDateTime.class);
            verify(loadDueSagaInstancesPort).loadDueAccountDeletions(now.capture(), anyInt());
            verify(countStalledSagaInstancesPort).countAccountDeletionsCreatedBefore(now.getValue().minus(STALLED_AFTER));
            verify(recordAccountDeletionMetricPort).stalled(2L);
            verifyNoInteractions(accountCleanupResender);
            assertThat(log.messages(Level.WARN)).containsExactly(
                    "[회원] 탈퇴 처리가 오래 끝나지 않음 - count=2, stalledAfter=PT1H");
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("멈춘 탈퇴가 없으면 0을 남기고 WARN은 없다")
    void recordsZeroWithoutWarn() {
        // given
        given(loadDueSagaInstancesPort.loadDueAccountDeletions(any(), anyInt())).willReturn(List.of());
        LogCapture log = LogCapture.of(ResendAccountCleanupHandler.class);

        try {
            // when
            handler.resendDue();

            // then
            verify(recordAccountDeletionMetricPort).stalled(0L);
            assertThat(log.messages(Level.WARN)).isEmpty();
        } finally {
            log.stop();
        }
    }

    private static SagaInstance pending() {
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        return SagaInstance.builder().sagaId(UuidCreator.getTimeOrderedEpoch()).type(SagaType.ACCOUNT_DELETION)
                .targetId(userId.toString()).state(SagaState.PENDING).attempts(1)
                .nextRetryAt(LocalDateTime.of(2026, 12, 9, 21, 1)).build();
    }
}
