package com.runiverse.running_service.application.user.command.profileimage;

import com.runiverse.running_service.application.user.common.UploadedImageVerifier;
import com.runiverse.running_service.application.user.common.UserImageType;
import com.runiverse.running_service.application.user.port.in.ChangeProfileImageUsecase;
import com.runiverse.running_service.application.user.port.out.UpdateProfileImagePort;
import com.runiverse.running_service.application.common.port.out.LoadPlayerProfilesPort;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.common.port.out.PlayerProfile;
import com.runiverse.running_service.application.user.port.out.PublishUserChangedPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.user.vo.ProfileImageKey;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class ChangeProfileImageHandler implements ChangeProfileImageUsecase {

    private final UploadedImageVerifier uploadedImageVerifier;
    private final UpdateProfileImagePort updateProfileImagePort;
    private final LockUserPort lockUserPort;
    private final LoadPlayerProfilesPort loadPlayerProfilesPort;
    private final PublishUserChangedPort publishUserChangedPort;

    @Override
    public ChangeProfileImageResult handle(ChangeProfileImageCommand command) {
        // 1. 본인 key인지, 실제로 올라갔는지, 크기·형식이 맞는지 확인 - 클라가 보낸 key를 믿지 않음
        String key = command.profileImageKey();
        uploadedImageVerifier.verify(UserImageType.PROFILE, command.userId(), key);

        // 2. 사용자 단위로 잠그고 user에 profile_image_key 업데이트 — 닉네임 변경과 겹쳐도 서로를 덮지 않는다(14-2)
        UserId userId = new UserId(command.userId());
        lockUserPort.lock(userId);
        updateProfileImagePort.updateProfileImage(userId, new ProfileImageKey(key));

        // 3. 러닝 세션에 알린다 — 온보딩을 마친 사용자만(닉네임이 없으면 보낼 프로필이 없다)
        publishCurrentProfile(userId);
        return new ChangeProfileImageResult(command.userId(), key);
    }

    private void publishCurrentProfile(UserId userId) {
        PlayerProfile profile = loadPlayerProfilesPort.loadProfiles(List.of(userId.value())).get(userId.value());
        if (profile != null) {
            publishUserChangedPort.publishChanged(userId, profile.nickname(), profile.profileImageKey());
        }
    }
}
