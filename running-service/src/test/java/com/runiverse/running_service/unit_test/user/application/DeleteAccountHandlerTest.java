package com.runiverse.running_service.unit_test.user.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.auth.port.out.BlockAccessTokenPort;
import com.runiverse.running_service.application.auth.port.out.DeleteRefreshTokenPort;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountDeletionRequester;
import com.runiverse.running_service.application.user.command.accountdeletion.DeleteAccountCommand;
import com.runiverse.running_service.application.user.command.accountdeletion.DeleteAccountHandler;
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
import static org.mockito.Mockito.inOrder;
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
    private DeleteRefreshTokenPort deleteRefreshTokenPort;
    @Mock
    private BlockAccessTokenPort blockAccessTokenPort;
    @Mock
    private AccountDeletionRequester accountDeletionRequester;

    @InjectMocks
    private DeleteAccountHandler handler;

    @Test
    @DisplayName("잠근 뒤 탈퇴 접수를 맡기고 계정은 지우지 않는다 (D-125)")
    void requestsCleanupAfterLocking() {
        // given
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(userId)))
                .thenReturn(Optional.of(onboardedSnapshot(userId)));

        // when
        handler.handle(new DeleteAccountCommand(userId, ACCESS_TOKEN_ID));

        // then - 기기 등록과 줄을 선 뒤 접수한다. 계정은 세션 정리 완료(14-6) 뒤에 지운다
        InOrder order = inOrder(lockUserPort, loadAccountSnapshotPort, accountDeletionRequester);
        order.verify(lockUserPort).lock(new UserId(userId));
        order.verify(loadAccountSnapshotPort).loadAccountSnapshot(new UserId(userId));
        order.verify(accountDeletionRequester).request(new UserId(userId));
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

    @Test
    @DisplayName("계정이 없으면 접수하지 않는다")
    void requestsNothingWhenAccountMissing() {
        // given -> 인증된 토큰인데 행이 없는 것은 데이터 이상이다
        UUID unknownUserId = UuidCreator.getTimeOrderedEpoch();
        when(loadAccountSnapshotPort.loadAccountSnapshot(new UserId(unknownUserId)))
                .thenReturn(Optional.empty());

        // when & then
        assertThatThrownBy(() ->
                handler.handle(new DeleteAccountCommand(unknownUserId, ACCESS_TOKEN_ID)))
                .isInstanceOf(UserNotFoundException.class);
        verifyNoInteractions(accountDeletionRequester, blockAccessTokenPort);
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
