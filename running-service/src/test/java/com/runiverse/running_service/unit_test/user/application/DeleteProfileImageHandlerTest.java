package com.runiverse.running_service.unit_test.user.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.common.port.out.LoadPlayerProfilesPort;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.common.port.out.PlayerProfile;
import com.runiverse.running_service.application.user.port.out.PublishUserChangedPort;
import com.runiverse.running_service.application.user.command.profileimage.DeleteProfileImageCommand;
import com.runiverse.running_service.application.user.command.profileimage.DeleteProfileImageHandler;
import com.runiverse.running_service.application.user.exception.UserNotFoundException;
import com.runiverse.running_service.application.user.port.out.ClearProfileImagePort;
import com.runiverse.running_service.domain.common.vo.UserId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("프로필 이미지 삭제 단위 테스트")
public class DeleteProfileImageHandlerTest {

    @Mock
    private ClearProfileImagePort clearProfileImagePort;

    @Mock
    private LockUserPort lockUserPort;

    @Mock
    private LoadPlayerProfilesPort loadPlayerProfilesPort;

    @Mock
    private PublishUserChangedPort publishUserChangedPort;

    @InjectMocks
    private DeleteProfileImageHandler handler;

    @Test
    @DisplayName("요청한 사용자의 프로필 이미지 연결을 끊는다")
    void clearsProfileImageOfRequestedUser() {
        // given
        UUID userId = UuidCreator.getTimeOrderedEpoch();

        // when
        handler.handle(new DeleteProfileImageCommand(userId));

        // then -> S3 삭제 없이 DB의 key만 끊는다
        verify(clearProfileImagePort).clearProfileImage(new UserId(userId));
    }

    @Test
    @DisplayName("이미지가 없는 사용자가 삭제해도 예외 없이 끝난다")
    void succeedsWhenUserHasNoProfileImage() {
        // given -> 포트는 이미 비어 있어도 그대로 성공한다. 삭제는 멱등이다
        UUID userId = UuidCreator.getTimeOrderedEpoch();

        // when & then
        assertThatCode(() -> handler.handle(new DeleteProfileImageCommand(userId)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("사용자가 없으면 포트의 예외를 그대로 전달한다")
    void propagatesUserNotFound() {
        // given
        UUID unknownUserId = UuidCreator.getTimeOrderedEpoch();
        doThrow(new UserNotFoundException())
                .when(clearProfileImagePort).clearProfileImage(new UserId(unknownUserId));

        // when & then -> 핸들러가 삼키지 않는다
        assertThatThrownBy(() -> handler.handle(new DeleteProfileImageCommand(unknownUserId)))
                .isInstanceOf(UserNotFoundException.class);
    }

    @Test
    @DisplayName("사진을 지우면 사진 key 없이 지금 프로필을 러닝 세션에 알린다")
    void publishesUserChangedWithoutImage() {
        // given
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        given(loadPlayerProfilesPort.loadProfiles(List.of(userId)))
                .willReturn(Map.of(userId, new PlayerProfile(userId, "완두콩", null, null)));

        // when
        handler.handle(new DeleteProfileImageCommand(userId));

        // then
        verify(lockUserPort).lock(new UserId(userId));
        verify(publishUserChangedPort).publishChanged(new UserId(userId), "완두콩", null);
    }

    @Test
    @DisplayName("온보딩 전 사용자는 보낼 프로필이 없어 알리지 않는다")
    void doesNotPublishBeforeOnboarding() {
        // given -> 프로필 조회는 온보딩 행과 조인해서, 온보딩 전이면 빈 결과다
        UUID userId = UuidCreator.getTimeOrderedEpoch();

        // when
        handler.handle(new DeleteProfileImageCommand(userId));

        // then
        verifyNoInteractions(publishUserChangedPort);
    }
}
