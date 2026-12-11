package com.runiverse.running_service.unit_test.user.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.match.common.AccountDeletionMatchLeaver;
import com.runiverse.running_service.application.saga.port.out.GenerateSagaIdPort;
import com.runiverse.running_service.application.saga.port.out.SaveSagaInstancePort;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountCleanupRetryProperties;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountDeletionRequester;
import com.runiverse.running_service.application.user.port.out.CheckAccountDeletingPort;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("세션 엔진 탈퇴 접수 단위 테스트")
class AccountDeletionRequesterTest {

    private static final UserId USER_ID = new UserId(UuidCreator.getTimeOrderedEpoch());
    private static final UUID SAGA_ID = UuidCreator.getTimeOrderedEpoch();

    @Mock
    private CheckAccountDeletingPort checkAccountDeletingPort;
    @Mock
    private AccountDeletionMatchLeaver accountDeletionMatchLeaver;
    @Mock
    private GenerateSagaIdPort generateSagaIdPort;
    @Mock
    private SaveSagaInstancePort saveSagaInstancePort;
    @Mock
    private PublishAccountCleanupRequestedPort publishAccountCleanupRequestedPort;

    private AccountDeletionRequester requester;

    @BeforeEach
    void setUp() {
        requester = new AccountDeletionRequester(checkAccountDeletingPort, accountDeletionMatchLeaver,
                generateSagaIdPort, saveSagaInstancePort, publishAccountCleanupRequestedPort,
                new AccountCleanupRetryProperties(Duration.ofMinutes(1), Duration.ofMinutes(30), Duration.ofHours(1)));
    }

    @Test
    @DisplayName("매칭 중인 신청을 정리한 뒤 정리 대기 saga를 열고 같은 saga ID로 정리 요청을 쓴다")
    void opensSagaAndWritesRequest() {
        // given
        given(generateSagaIdPort.generate()).willReturn(SAGA_ID);
        LocalDateTime before = LocalDateTime.now();

        // when
        requester.request(USER_ID);

        // then
        InOrder order = inOrder(accountDeletionMatchLeaver, saveSagaInstancePort, publishAccountCleanupRequestedPort);
        order.verify(accountDeletionMatchLeaver).leaveIfMatching(USER_ID);
        ArgumentCaptor<SagaInstance> saga = ArgumentCaptor.forClass(SagaInstance.class);
        order.verify(saveSagaInstancePort).save(saga.capture());
        ArgumentCaptor<LocalDateTime> requestedAt = ArgumentCaptor.forClass(LocalDateTime.class);
        order.verify(publishAccountCleanupRequestedPort).publish(eq(SAGA_ID), eq(USER_ID), requestedAt.capture());

        SagaInstance saved = saga.getValue();
        assertThat(saved.getSagaId()).isEqualTo(SAGA_ID);
        assertThat(saved.getType()).isEqualTo(SagaType.ACCOUNT_DELETION);
        assertThat(saved.getTargetId()).isEqualTo(USER_ID.value().toString());
        assertThat(saved.getState()).isEqualTo(SagaState.PENDING);
        assertThat(saved.getAttempts()).isOne();
        // 첫 다시 보내기는 요청 뒤 간격의 첫 칸(1분)이다(D-89 · D-127)
        assertThat(requestedAt.getValue()).isAfterOrEqualTo(before);
        assertThat(saved.getNextRetryAt()).contains(requestedAt.getValue().plus(Duration.ofMinutes(1)));
    }

    @Test
    @DisplayName("이미 탈퇴 처리 중이면 saga를 새로 열지 않는다")
    void skipsWhenAlreadyDeleting() {
        // given -> 앞선 탈퇴의 saga가 다시 보내기로 끝낸다
        given(checkAccountDeletingPort.isDeleting(USER_ID)).willReturn(true);

        // when
        requester.request(USER_ID);

        // then
        verifyNoInteractions(accountDeletionMatchLeaver, generateSagaIdPort, saveSagaInstancePort,
                publishAccountCleanupRequestedPort);
    }

    @Test
    @DisplayName("처리 중인지 먼저 본다")
    void checksDeletingFirst() {
        // given
        given(generateSagaIdPort.generate()).willReturn(SAGA_ID);

        // when
        requester.request(USER_ID);

        // then
        InOrder order = inOrder(checkAccountDeletingPort, accountDeletionMatchLeaver);
        order.verify(checkAccountDeletingPort).isDeleting(USER_ID);
        order.verify(accountDeletionMatchLeaver).leaveIfMatching(any());
    }
}
