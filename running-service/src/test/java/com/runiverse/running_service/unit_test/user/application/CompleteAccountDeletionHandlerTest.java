package com.runiverse.running_service.unit_test.user.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_service.application.match.port.out.ExistsActiveApplicationPort;
import com.runiverse.running_service.application.running.common.ParticipantEndReason;
import com.runiverse.running_service.application.running.common.ParticipantResult;
import com.runiverse.running_service.application.running.common.ParticipantResultApplier;
import com.runiverse.running_service.application.running.common.ResultRoomStatus;
import com.runiverse.running_service.application.saga.port.out.LockSagaInstancePort;
import com.runiverse.running_service.application.saga.port.out.UpdateSagaInstancePort;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountRemover;
import com.runiverse.running_service.application.user.command.accountdeletion.CompleteAccountDeletionCommand;
import com.runiverse.running_service.application.user.command.accountdeletion.CompleteAccountDeletionHandler;
import com.runiverse.running_service.application.user.exception.AccountCleanupNotApplicableException;
import com.runiverse.running_service.application.user.port.out.AccountSnapshot;
import com.runiverse.running_service.application.user.port.out.LoadAccountSnapshotPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.saga.SagaInstance;
import com.runiverse.running_service.domain.saga.vo.SagaRetryBackoff;
import com.runiverse.running_service.domain.saga.vo.SagaState;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 정리 완료 반영 단위 테스트")
class CompleteAccountDeletionHandlerTest {

    private static final SagaRetryBackoff BACKOFF = new SagaRetryBackoff(Duration.ofMinutes(1), Duration.ofMinutes(30));

    private static final String TOPIC = "test.account-cleanup.completed";
    private static final String EVENT_ID = "01a1ee0f-4fee-7741-a7b1-7eeb86bb36b2";
    private static final UUID SAGA_ID = UuidCreator.getTimeOrderedEpoch();
    private static final UUID USER_ID = UuidCreator.getTimeOrderedEpoch();
    private static final LocalDateTime REQUESTED_AT = LocalDateTime.of(2026, 12, 9, 21, 30);

    @Mock
    private RecordInboxEventPort recordInboxEventPort;
    @Mock
    private LockUserPort lockUserPort;
    @Mock
    private LockSagaInstancePort lockSagaInstancePort;
    @Mock
    private UpdateSagaInstancePort updateSagaInstancePort;
    @Mock
    private ParticipantResultApplier participantResultApplier;
    @Mock
    private ExistsActiveApplicationPort existsActiveApplicationPort;
    @Mock
    private LoadAccountSnapshotPort loadAccountSnapshotPort;
    @Mock
    private AccountRemover accountRemover;

    @InjectMocks
    private CompleteAccountDeletionHandler handler;

    @Test
    @DisplayName("결과를 반영하고 남은 자리가 없으면 계정을 지우고 saga를 끝낸다")
    void appliesResultDeletesAndCompletes() {
        // given
        givenFirstEvent();
        givenSaga(pendingSaga(USER_ID));
        AccountSnapshot snapshot = snapshot();
        given(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(USER_ID))).willReturn(Optional.of(snapshot));
        ParticipantResult result = result(USER_ID);

        // when
        handler.handle(command(Optional.of(result)));

        // then -> 반영이 자리를 풀어야 남은 자리 검사를 통과한다. 지우기와 saga 끝은 한 트랜잭션이다
        InOrder order = inOrder(lockUserPort, lockSagaInstancePort, participantResultApplier,
                existsActiveApplicationPort, accountRemover, updateSagaInstancePort);
        order.verify(lockUserPort).lock(new UserId(USER_ID));
        order.verify(lockSagaInstancePort).lockById(SAGA_ID);
        order.verify(participantResultApplier).apply(result);
        order.verify(existsActiveApplicationPort).existsActive(new UserId(USER_ID));
        order.verify(accountRemover).remove(snapshot);
        SagaInstance updated = updatedSaga();
        assertThat(updated.getState()).isEqualTo(SagaState.COMPLETED);
        assertThat(updated.getNextRetryAt()).isEmpty();
    }

    @Test
    @DisplayName("정산할 러닝이 없었으면 반영 없이 지운다")
    void deletesWithoutResult() {
        // given
        givenFirstEvent();
        givenSaga(pendingSaga(USER_ID));
        given(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(USER_ID))).willReturn(Optional.of(snapshot()));

        // when
        handler.handle(command(Optional.empty()));

        // then
        verifyNoInteractions(participantResultApplier);
        verify(accountRemover).remove(any());
        assertThat(updatedSaga().getState()).isEqualTo(SagaState.COMPLETED);
    }

    @Test
    @DisplayName("넘긴 자리가 남았으면 지우지 않고 정리 대기로 두며 까닭을 남긴다")
    void defersWhenSeatRemains() {
        // given -> 결과가 결과 토픽으로 오는 중이거나, 세션이 방 확정보다 정리 요청을 먼저 받았다(D-93)
        givenFirstEvent();
        givenSaga(pendingSaga(USER_ID));
        given(existsActiveApplicationPort.existsActive(new UserId(USER_ID))).willReturn(true);

        // when
        handler.handle(command(Optional.empty()));

        // then -> 다시 보낼 시각은 그대로라 다시 보내기가 같은 saga로 다시 요청한다
        verifyNoInteractions(accountRemover, loadAccountSnapshotPort);
        SagaInstance updated = updatedSaga();
        assertThat(updated.getState()).isEqualTo(SagaState.PENDING);
        assertThat(updated.getLastError()).contains("넘긴 자리가 남아 있다");
        assertThat(updated.getNextRetryAt()).contains(REQUESTED_AT.plusMinutes(1));
    }

    @Test
    @DisplayName("이미 처리한 이벤트면 아무것도 하지 않는다")
    void skipsDuplicateEvent() {
        // given
        given(recordInboxEventPort.recordIfAbsent(anyString(), anyString(), anyString(), anyString()))
                .willReturn(false);

        // when
        handler.handle(command(Optional.of(result(USER_ID))));

        // then
        verifyNoInteractions(lockUserPort, lockSagaInstancePort, participantResultApplier, accountRemover,
                updateSagaInstancePort);
    }

    @Test
    @DisplayName("이미 끝난 saga면 늦게 온 완료로 보고 아무것도 바꾸지 않는다")
    void skipsCompletedSaga() {
        // given -> 다시 보낸 요청의 완료가 앞선 완료보다 늦게 왔다
        givenFirstEvent();
        givenSaga(SagaInstance.builder()
                .sagaId(SAGA_ID).type(pendingSaga(USER_ID).getType()).targetId(USER_ID.toString())
                .state(SagaState.COMPLETED).attempts(2).build());

        // when
        handler.handle(command(Optional.empty()));

        // then
        verifyNoInteractions(participantResultApplier, existsActiveApplicationPort, accountRemover,
                updateSagaInstancePort);
    }

    @Test
    @DisplayName("saga가 없으면 쓸 수 없는 완료라 보관되게 던진다")
    void rejectsMissingSaga() {
        // given
        givenFirstEvent();
        given(lockSagaInstancePort.lockById(SAGA_ID)).willReturn(Optional.empty());

        // when & then
        assertThatThrownBy(() -> handler.handle(command(Optional.empty())))
                .isInstanceOf(AccountCleanupNotApplicableException.class);
        verifyNoInteractions(accountRemover);
    }

    @Test
    @DisplayName("다른 사용자의 saga면 보관되게 던진다")
    void rejectsSagaOfAnotherUser() {
        // given
        givenFirstEvent();
        givenSaga(pendingSaga(UuidCreator.getTimeOrderedEpoch()));

        // when & then
        assertThatThrownBy(() -> handler.handle(command(Optional.empty())))
                .isInstanceOf(AccountCleanupNotApplicableException.class);
        verifyNoInteractions(participantResultApplier, accountRemover);
    }

    @Test
    @DisplayName("결과의 사용자가 봉투와 다르면 반영하지 않고 던진다")
    void rejectsResultOfAnotherUser() {
        // given
        givenFirstEvent();
        givenSaga(pendingSaga(USER_ID));

        // when & then
        assertThatThrownBy(() -> handler.handle(command(Optional.of(result(UuidCreator.getTimeOrderedEpoch())))))
                .isInstanceOf(AccountCleanupNotApplicableException.class);
        verify(participantResultApplier, never()).apply(any());
        verifyNoInteractions(accountRemover);
    }

    private void givenFirstEvent() {
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, USER_ID.toString(), "{}")).willReturn(true);
    }

    private void givenSaga(SagaInstance saga) {
        given(lockSagaInstancePort.lockById(SAGA_ID)).willReturn(Optional.of(saga));
    }

    private SagaInstance updatedSaga() {
        ArgumentCaptor<SagaInstance> captor = ArgumentCaptor.forClass(SagaInstance.class);
        verify(updateSagaInstancePort).update(captor.capture());
        return captor.getValue();
    }

    private static SagaInstance pendingSaga(UUID target) {
        return SagaInstance.startAccountDeletion(SAGA_ID, new UserId(target), REQUESTED_AT, BACKOFF);
    }

    private static CompleteAccountDeletionCommand command(Optional<ParticipantResult> result) {
        return new CompleteAccountDeletionCommand(TOPIC, EVENT_ID, SAGA_ID, USER_ID, result, "{}");
    }

    private static ParticipantResult result(UUID userId) {
        return new ParticipantResult(new RunningRoomId(1_000_125L), new UserId(userId), 1_000_301L,
                ParticipantEndReason.ACCOUNT_DELETION, RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY, null, null,
                ResultRoomStatus.IN_PROGRESS, null);
    }

    private static AccountSnapshot snapshot() {
        return new AccountSnapshot(USER_ID, "runner@example.com", LocalDateTime.of(2026, 1, 1, 9, 0),
                null, null, null, null, null, null, null, null);
    }
}
