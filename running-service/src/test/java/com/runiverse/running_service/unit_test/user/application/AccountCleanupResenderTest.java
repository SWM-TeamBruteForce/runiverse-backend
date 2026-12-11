package com.runiverse.running_service.unit_test.user.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.saga.port.out.LockSagaInstancePort;
import com.runiverse.running_service.application.saga.port.out.UpdateSagaInstancePort;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountCleanupResender;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountCleanupRetryProperties;
import com.runiverse.running_service.application.user.port.out.PublishAccountCleanupRequestedPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.saga.SagaInstance;
import com.runiverse.running_service.domain.saga.vo.SagaState;
import com.runiverse.running_service.domain.saga.vo.SagaType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 정리 다시 요청 한 건 단위 테스트")
class AccountCleanupResenderTest {

    private static final UUID SAGA_ID = UuidCreator.getTimeOrderedEpoch();
    private static final UserId USER_ID = new UserId(UuidCreator.getTimeOrderedEpoch());
    private static final LocalDateTime REQUESTED_AT = LocalDateTime.of(2026, 12, 9, 21, 0);
    private static final LocalDateTime NOW = REQUESTED_AT.plusMinutes(1);

    @Mock
    private LockUserPort lockUserPort;
    @Mock
    private LockSagaInstancePort lockSagaInstancePort;
    @Mock
    private UpdateSagaInstancePort updateSagaInstancePort;
    @Mock
    private PublishAccountCleanupRequestedPort publishAccountCleanupRequestedPort;

    private AccountCleanupResender resender;

    @BeforeEach
    void setUp() {
        resender = new AccountCleanupResender(lockUserPort, lockSagaInstancePort, updateSagaInstancePort,
                publishAccountCleanupRequestedPort,
                new AccountCleanupRetryProperties(Duration.ofMinutes(1), Duration.ofMinutes(30), Duration.ofHours(1)));
    }

    @Test
    @DisplayName("사용자 → saga 순서로 잠근 뒤 시도를 올리고 같은 saga ID로 정리 요청을 다시 쓴다")
    void resendsWithSameSagaId() {
        // given
        given(lockSagaInstancePort.lockById(SAGA_ID)).willReturn(Optional.of(pending(REQUESTED_AT.plusMinutes(1))));

        // when
        boolean resent = resender.resend(SAGA_ID, USER_ID, NOW);

        // then
        assertThat(resent).isTrue();
        InOrder order = inOrder(lockUserPort, lockSagaInstancePort, updateSagaInstancePort,
                publishAccountCleanupRequestedPort);
        order.verify(lockUserPort).lock(USER_ID);
        order.verify(lockSagaInstancePort).lockById(SAGA_ID);
        ArgumentCaptor<SagaInstance> updated = ArgumentCaptor.forClass(SagaInstance.class);
        order.verify(updateSagaInstancePort).update(updated.capture());
        order.verify(publishAccountCleanupRequestedPort).publish(SAGA_ID, USER_ID, NOW);
        assertThat(updated.getValue().getAttempts()).isEqualTo(2);
        assertThat(updated.getValue().getNextRetryAt()).contains(NOW.plusMinutes(2));
    }

    @Test
    @DisplayName("잠그고 보니 다른 인스턴스가 먼저 보내 시각이 밀렸으면 보내지 않는다")
    void skipsWhenAlreadyResent() {
        // given -> 집을 때는 지났지만 잠근 뒤 보니 다음 시각이 뒤로 갔다
        given(lockSagaInstancePort.lockById(SAGA_ID)).willReturn(Optional.of(pending(NOW.plusMinutes(2))));

        // when
        boolean resent = resender.resend(SAGA_ID, USER_ID, NOW);

        // then
        assertThat(resent).isFalse();
        verifyNoInteractions(updateSagaInstancePort, publishAccountCleanupRequestedPort);
    }

    @Test
    @DisplayName("잠그기 전에 정리 완료가 끝냈으면 보내지 않는다")
    void skipsCompleted() {
        // given
        SagaInstance completed = SagaInstance.builder().sagaId(SAGA_ID).type(SagaType.ACCOUNT_DELETION)
                .targetId(USER_ID.value().toString()).state(SagaState.COMPLETED).attempts(1).build();
        given(lockSagaInstancePort.lockById(SAGA_ID)).willReturn(Optional.of(completed));

        // when
        boolean resent = resender.resend(SAGA_ID, USER_ID, NOW);

        // then
        assertThat(resent).isFalse();
        verifyNoInteractions(updateSagaInstancePort, publishAccountCleanupRequestedPort);
    }

    @Test
    @DisplayName("saga 줄이 없으면 보내지 않는다")
    void skipsMissing() {
        // given
        given(lockSagaInstancePort.lockById(SAGA_ID)).willReturn(Optional.empty());

        // when
        boolean resent = resender.resend(SAGA_ID, USER_ID, NOW);

        // then
        assertThat(resent).isFalse();
        verify(lockUserPort).lock(USER_ID);
        verifyNoInteractions(updateSagaInstancePort, publishAccountCleanupRequestedPort);
    }

    private static SagaInstance pending(LocalDateTime nextRetryAt) {
        return SagaInstance.builder().sagaId(SAGA_ID).type(SagaType.ACCOUNT_DELETION)
                .targetId(USER_ID.value().toString()).state(SagaState.PENDING).attempts(1)
                .nextRetryAt(nextRetryAt).build();
    }
}
