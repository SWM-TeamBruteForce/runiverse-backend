package com.runiverse.running_service.unit_test.user.application;

import org.junit.jupiter.api.Nested;
import static org.mockito.Mockito.lenient;
import org.junit.jupiter.api.BeforeEach;
import com.runiverse.running_service.domain.running.engine.vo.RunningEngine;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountDeletionRequester;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountRemover;
import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.auth.port.out.BlockAccessTokenPort;
import com.runiverse.running_service.application.auth.port.out.DeleteRefreshTokenPort;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.running.command.accountdeletion.SettleRunningForAccountDeletionCommand;
import com.runiverse.running_service.application.running.exception.RunningFinishInProgressException;
import com.runiverse.running_service.application.running.exception.RunningTrackUnavailableException;
import com.runiverse.running_service.application.running.port.in.SettleRunningForAccountDeletionUsecase;
import com.runiverse.running_service.application.user.command.accountdeletion.DeleteAccountCommand;
import com.runiverse.running_service.application.user.command.accountdeletion.DeleteAccountHandler;
import com.runiverse.running_service.application.user.exception.AccountDeletionUnavailableException;
import com.runiverse.running_service.application.user.exception.UserNotFoundException;
import com.runiverse.running_service.application.user.port.out.AccountSnapshot;
import com.runiverse.running_service.application.user.port.out.LoadAccountSnapshotPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.user.vo.Gender;
import com.runiverse.running_service.domain.user.vo.Provider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("회원탈퇴 단위 테스트")
public class DeleteAccountHandlerTest {

    private static final String ACCESS_TOKEN_ID = "jti-access-1";
    private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

    @Mock
    private LockUserPort lockUserPort;
    @Mock
    private LoadAccountSnapshotPort loadAccountSnapshotPort;
    @Mock
    private SettleRunningForAccountDeletionUsecase settleRunningForAccountDeletionUsecase;
    @Mock
    private DeleteRefreshTokenPort deleteRefreshTokenPort;
    @Mock
    private BlockAccessTokenPort blockAccessTokenPort;
    @Mock
    private LoadRunningEnginePort loadRunningEnginePort;
    @Mock
    private AccountDeletionRequester accountDeletionRequester;
    @Mock
    private AccountRemover accountRemover;

    @InjectMocks
    private DeleteAccountHandler handler;

    // 기본은 옛 엔진이다 — 지금 운영 값이고, 아래 테스트 대부분이 동기 탈퇴를 본다. 세션 엔진은 SessionEngine에서 덮어쓴다.
    // 스냅샷이 없어 엔진을 읽기 전에 끝나는 테스트도 있어 lenient다
    @BeforeEach
    void setUpEngine() {
        lenient().when(loadRunningEnginePort.load()).thenReturn(RunningEngine.LEGACY);
    }

    @Test
    @DisplayName("읽기 전에 유저를 잠근다")
    void locksUserBeforeReading() {
        // given
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(userId)))
                .thenReturn(Optional.of(notOnboardedSnapshot(userId)));

        // when
        handler.handle(new DeleteAccountCommand(userId, ACCESS_TOKEN_ID));

        // then -> 기기 등록과 줄을 서야 지운 뒤에 기기 행이 새로 생기지 않는다. 지우기는 읽은 스냅샷으로 한다
        InOrder order = inOrder(lockUserPort, loadAccountSnapshotPort, accountRemover);
        order.verify(lockUserPort).lock(new UserId(userId));
        order.verify(loadAccountSnapshotPort).loadAccountSnapshot(new UserId(userId));
        order.verify(accountRemover).remove(notOnboardedSnapshot(userId));
    }

    @Test
    @DisplayName("계정을 지우기 전에 진행 중인 러닝을 정리한다")
    void settlesRunningBeforeDeletingAccount() {
        // given
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(userId)))
                .thenReturn(Optional.of(notOnboardedSnapshot(userId)));

        // when
        handler.handle(new DeleteAccountCommand(userId, ACCESS_TOKEN_ID));

        // then
        InOrder order = inOrder(settleRunningForAccountDeletionUsecase, accountRemover);
        order.verify(settleRunningForAccountDeletionUsecase)
                .handle(new SettleRunningForAccountDeletionCommand(userId));
        order.verify(accountRemover).remove(any());
    }

    @Test
    @DisplayName("계정을 지운 뒤 현재 액세스 토큰을 차단한다")
    void revokesBothTokens() {
        // given
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(userId)))
                .thenReturn(Optional.of(notOnboardedSnapshot(userId)));

        // when
        handler.handle(new DeleteAccountCommand(userId, ACCESS_TOKEN_ID));

        // then -> refresh는 지우기 단계가 지운다. 액세스 토큰은 남은 유효 기간 동안 살아 있어 따로 막아야 한다
        InOrder order = inOrder(accountRemover, blockAccessTokenPort);
        order.verify(accountRemover).remove(any());
        order.verify(blockAccessTokenPort).block(ACCESS_TOKEN_ID);
    }

    @Test
    @DisplayName("계정이 없으면 아무것도 지우지 않는다")
    void deletesNothingWhenAccountMissing() {
        // given -> 인증된 토큰인데 행이 없는 것은 데이터 이상이다
        UUID unknownUserId = UuidCreator.getTimeOrderedEpoch();
        when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(unknownUserId)))
                .thenReturn(Optional.empty());

        // when & then
        assertThatThrownBy(() ->
                handler.handle(new DeleteAccountCommand(unknownUserId, ACCESS_TOKEN_ID)))
                .isInstanceOf(UserNotFoundException.class);
        verifyNoInteractions(accountRemover, blockAccessTokenPort);
    }

    @Test
    @DisplayName("러닝 정리 중 트랙을 못 읽으면 탈퇴용 일시 장애로 바꿔 던지고 계정을 지우지 않는다")
    void wrapsTrackUnavailable() {
        // given
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(userId)))
                .thenReturn(Optional.of(onboardedSnapshot(userId)));
        doThrow(new RunningTrackUnavailableException())
                .when(settleRunningForAccountDeletionUsecase).handle(any());

        // when & then - WS용 코드·문구가 탈퇴 응답으로 새어 나가지 않는다
        assertThatThrownBy(() -> handler.handle(new DeleteAccountCommand(userId, ACCESS_TOKEN_ID)))
                .isInstanceOf(AccountDeletionUnavailableException.class);
        verify(accountRemover, never()).remove(any());
    }

    @Test
    @DisplayName("다른 연결이 그 러닝을 끝내는 중이면(끝내기 임대) 탈퇴를 잠시 뒤 다시 하라고 돌려보낸다")
    void rejectsWhenRunningFinishIsInProgress() {
        // given - 탈퇴 정리가 부르는 끝내기가 임대에 막혔다(D-82). 코드는 WS용 RUNNING_TRACK_UNAVAILABLE이다
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(userId)))
                .thenReturn(Optional.of(onboardedSnapshot(userId)));
        doThrow(new RunningFinishInProgressException())
                .when(settleRunningForAccountDeletionUsecase).handle(any());

        // when & then - 그대로 흘리면 REST 노출 목록에 없는 코드라 500으로 가려진다. 계정은 지우지 않는다
        assertThatThrownBy(() -> handler.handle(new DeleteAccountCommand(userId, ACCESS_TOKEN_ID)))
                .isInstanceOf(AccountDeletionUnavailableException.class);
        verify(accountRemover, never()).remove(any());
    }

    @Nested
    @DisplayName("세션 엔진이면 접수만 한다 (D-125)")
    class SessionEngine {

        @BeforeEach
        void setUpSessionEngine() {
            when(loadRunningEnginePort.load()).thenReturn(RunningEngine.SESSION);
        }

        @Test
        @DisplayName("잠근 뒤 탈퇴 접수를 맡기고 계정은 지우지 않는다")
        void requestsCleanupWithoutDeleting() {
            // given
            UUID userId = UuidCreator.getTimeOrderedEpoch();
            when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(userId)))
                    .thenReturn(Optional.of(onboardedSnapshot(userId)));

            // when
            handler.handle(new DeleteAccountCommand(userId, ACCESS_TOKEN_ID));

            // then - 계정은 세션 정리 완료(14-6) 뒤에 지운다. 옛 엔진 정산도 부르지 않는다
            InOrder order = inOrder(lockUserPort, accountDeletionRequester);
            order.verify(lockUserPort).lock(new UserId(userId));
            order.verify(accountDeletionRequester).request(new UserId(userId));
            verifyNoInteractions(settleRunningForAccountDeletionUsecase, accountRemover);
        }

        @Test
        @DisplayName("접수와 함께 토큰을 막는다")
        void revokesTokensOnRequest() {
            // given
            UUID userId = UuidCreator.getTimeOrderedEpoch();
            when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(userId)))
                    .thenReturn(Optional.of(notOnboardedSnapshot(userId)));

            // when
            handler.handle(new DeleteAccountCommand(userId, ACCESS_TOKEN_ID));

            // then - 응답은 같은 204라 앱은 로그아웃한다. 남은 토큰으로 다시 들어오지 못하게 지금 막는다
            verify(deleteRefreshTokenPort).delete(new UserId(userId));
            verify(blockAccessTokenPort).block(ACCESS_TOKEN_ID);
        }
    }

    private AccountSnapshot onboardedSnapshot(UUID userId) {
        return new AccountSnapshot(
                userId, "runner@example.com", JOINED_AT,
                Provider.KAKAO, "kakao-1",
                "러너킴", Gender.MALE, LocalDate.of(1995, 3, 1),
                330, new BigDecimal("70.0"), new BigDecimal("175.0"));
    }

    private AccountSnapshot notOnboardedSnapshot(UUID userId) {
        return new AccountSnapshot(
                userId, "runner@example.com", JOINED_AT,
                null, null,
                null, null, null, null, null, null);
    }
}
