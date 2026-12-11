package com.runiverse.running_service.unit_test.user.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.auth.port.out.DeleteRefreshTokenPort;
import com.runiverse.running_service.application.common.port.out.FlushPendingChangesPort;
import com.runiverse.running_service.application.device.port.out.DeleteUserDevicesPort;
import com.runiverse.running_service.application.user.command.accountdeletion.AccountRemover;
import com.runiverse.running_service.application.user.command.accountdeletion.KakaoUnlinkRequestedEvent;
import com.runiverse.running_service.application.user.port.out.AccountSnapshot;
import com.runiverse.running_service.application.user.port.out.DeleteUserPort;
import com.runiverse.running_service.application.user.port.out.PublishUserChangedPort;
import com.runiverse.running_service.application.user.port.out.SaveDeletedUserPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.user.DeletedUser;
import com.runiverse.running_service.domain.user.vo.Gender;
import com.runiverse.running_service.domain.user.vo.LoginType;
import com.runiverse.running_service.domain.user.vo.Provider;
import com.runiverse.running_service.domain.user.vo.ProviderId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("계정 지우기 단계 단위 테스트")
class AccountRemoverTest {

    private static final UUID USER_ID = UuidCreator.getTimeOrderedEpoch();
    private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 1, 1, 9, 0);

    @Mock
    private SaveDeletedUserPort saveDeletedUserPort;
    @Mock
    private DeleteUserDevicesPort deleteUserDevicesPort;
    @Mock
    private FlushPendingChangesPort flushPendingChangesPort;
    @Mock
    private DeleteUserPort deleteUserPort;
    @Mock
    private DeleteRefreshTokenPort deleteRefreshTokenPort;
    @Mock
    private PublishUserChangedPort publishUserChangedPort;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private AccountRemover remover;

    @Test
    @DisplayName("스냅샷 → 기기 → 미룬 쓰기 → 계정 순서로 지운다")
    void deletesInOrder() {
        // when
        remover.remove(notOnboardedSnapshot());

        // then -> 계정을 먼저 지우면 옮길 값이 사라지고, 미룬 초대 LEFT가 CASCADE에 먼저 지워진다(#116).
        //         FK가 붙지 않은 DB도 있어 기기는 CASCADE에 기대지 않는다
        InOrder order = inOrder(saveDeletedUserPort, deleteUserDevicesPort, flushPendingChangesPort, deleteUserPort);
        order.verify(saveDeletedUserPort).saveDeletedUser(any());
        order.verify(deleteUserDevicesPort).deleteAll(new UserId(USER_ID));
        order.verify(flushPendingChangesPort).flushPendingChanges();
        order.verify(deleteUserPort).deleteUser(new UserId(USER_ID));
    }

    @Test
    @DisplayName("refresh를 지우고 러닝 세션에 탈퇴 끝을 알린다")
    void revokesRefreshAndPublishesDeleted() {
        // when
        remover.remove(notOnboardedSnapshot());

        // then
        verify(deleteRefreshTokenPort).delete(new UserId(USER_ID));
        verify(publishUserChangedPort).publishDeleted(new UserId(USER_ID));
    }

    @Test
    @DisplayName("온보딩을 마친 계정은 파생값까지 스냅샷에 담는다")
    void snapshotKeepsDerivedValuesWhenOnboarded() {
        // when
        remover.remove(onboardedSnapshot());

        // then -> 체중·신장은 BMI로, 생년월일은 연도로 바뀐다
        DeletedUser saved = savedDeletedUser();
        assertThat(saved.getBirthYear()).contains(1995);
        assertThat(saved.getBmi()).isPresent();
        assertThat(saved.getLoginType()).isEqualTo(LoginType.KAKAO);
    }

    @Test
    @DisplayName("온보딩 전 계정은 가입 수단만 남기고 온보딩 값은 비운다")
    void snapshotLeavesOnboardingEmptyWhenNotOnboarded() {
        // when -> 소셜 연동이 없으면 LOCAL이다
        remover.remove(notOnboardedSnapshot());

        // then
        DeletedUser saved = savedDeletedUser();
        assertThat(saved.getLoginType()).isEqualTo(LoginType.LOCAL);
        assertThat(saved.getNickname()).isEmpty();
        assertThat(saved.getBmi()).isEmpty();
    }

    @Test
    @DisplayName("카카오 계정이면 연동 해제를 요청한다")
    void requestsKakaoUnlinkWhenKakaoAccount() {
        // when
        remover.remove(onboardedSnapshot());

        // then -> 커밋 뒤에 끊는다. oauth_users를 지우기 전에 확보한 provider_id를 쓴다
        verify(eventPublisher).publishEvent(new KakaoUnlinkRequestedEvent(new ProviderId("kakao-1")));
    }

    @Test
    @DisplayName("로컬 계정이면 연동 해제를 요청하지 않는다")
    void skipsKakaoUnlinkWhenLocalAccount() {
        // when
        remover.remove(notOnboardedSnapshot());

        // then
        verify(eventPublisher, never()).publishEvent(any(KakaoUnlinkRequestedEvent.class));
    }

    private DeletedUser savedDeletedUser() {
        ArgumentCaptor<DeletedUser> captor = ArgumentCaptor.forClass(DeletedUser.class);
        verify(saveDeletedUserPort).saveDeletedUser(captor.capture());
        return captor.getValue();
    }

    private static AccountSnapshot onboardedSnapshot() {
        return new AccountSnapshot(
                USER_ID, "runner@example.com", JOINED_AT,
                Provider.KAKAO, "kakao-1",
                "러너킴", Gender.MALE, LocalDate.of(1995, 3, 1),
                330, new BigDecimal("70.0"), new BigDecimal("175.0"));
    }

    private static AccountSnapshot notOnboardedSnapshot() {
        return new AccountSnapshot(
                USER_ID, "runner@example.com", JOINED_AT,
                null, null,
                null, null, null, null, null, null);
    }
}
