package com.runiverse.running_service.unit_test.user.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.common.port.out.LoadPlayerProfilesPort;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.common.port.out.PlayerProfile;
import com.runiverse.running_service.application.user.command.profileimage.ChangeProfileImageCommand;
import com.runiverse.running_service.application.user.command.profileimage.ChangeProfileImageHandler;
import com.runiverse.running_service.application.user.common.UploadedImageVerifier;
import com.runiverse.running_service.application.user.common.UserImageType;
import com.runiverse.running_service.application.user.port.out.PublishUserChangedPort;
import com.runiverse.running_service.application.user.port.out.UpdateProfileImagePort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.user.vo.ProfileImageKey;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("프로필 사진 반영 단위 테스트")
class ChangeProfileImageHandlerTest {

    @Mock
    private UploadedImageVerifier uploadedImageVerifier;
    @Mock
    private UpdateProfileImagePort updateProfileImagePort;
    @Mock
    private LockUserPort lockUserPort;
    @Mock
    private LoadPlayerProfilesPort loadPlayerProfilesPort;
    @Mock
    private PublishUserChangedPort publishUserChangedPort;

    @InjectMocks
    private ChangeProfileImageHandler handler;

    @Test
    @DisplayName("올라간 사진을 확인하고, 사용자를 잠근 뒤 반영하고, 바뀐 프로필 전체를 러닝 세션에 알린다")
    void publishesUserChangedAfterUpdate() {
        // given
        UUID userId = UuidCreator.getTimeOrderedEpoch();
        String key = "profiles/" + userId + "/a.jpg";
        given(loadPlayerProfilesPort.loadProfiles(List.of(userId)))
                .willReturn(Map.of(userId, new PlayerProfile(userId, "완두콩", key, null)));

        // when
        handler.handle(new ChangeProfileImageCommand(userId, key));

        // then
        InOrder order = inOrder(uploadedImageVerifier, lockUserPort, updateProfileImagePort, publishUserChangedPort);
        order.verify(uploadedImageVerifier).verify(UserImageType.PROFILE, userId, key);
        order.verify(lockUserPort).lock(new UserId(userId));
        order.verify(updateProfileImagePort).updateProfileImage(new UserId(userId), new ProfileImageKey(key));
        order.verify(publishUserChangedPort).publishChanged(new UserId(userId), "완두콩", key);
    }

    @Test
    @DisplayName("온보딩 전 사용자는 보낼 프로필이 없어 알리지 않는다")
    void doesNotPublishBeforeOnboarding() {
        // given
        UUID userId = UuidCreator.getTimeOrderedEpoch();

        // when
        handler.handle(new ChangeProfileImageCommand(userId, "profiles/" + userId + "/a.jpg"));

        // then
        verifyNoInteractions(publishUserChangedPort);
    }
}
