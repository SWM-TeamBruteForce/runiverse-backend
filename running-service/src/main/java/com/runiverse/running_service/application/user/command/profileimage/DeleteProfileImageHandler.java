package com.runiverse.running_service.application.user.command.profileimage;

import com.runiverse.running_service.application.user.port.in.DeleteProfileImageUsecase;
import com.runiverse.running_service.application.user.port.out.ClearProfileImagePort;
import com.runiverse.running_service.application.common.port.out.LoadPlayerProfilesPort;
import com.runiverse.running_service.application.common.port.out.LockUserPort;
import com.runiverse.running_service.application.common.port.out.PlayerProfile;
import com.runiverse.running_service.application.user.port.out.PublishUserChangedPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional
public class DeleteProfileImageHandler implements DeleteProfileImageUsecase {

    private final ClearProfileImagePort clearProfileImagePort;
    private final LockUserPort lockUserPort;
    private final LoadPlayerProfilesPort loadPlayerProfilesPort;
    private final PublishUserChangedPort publishUserChangedPort;

    @Override
    public void handle(DeleteProfileImageCommand command) {
        // s3 객체를 지우지 않고 DB의 key연결을 끊는다. 사용자 단위로 잠가 닉네임 변경과 서로를 덮지 않게 한다(14-2)
        UserId userId = new UserId(command.userId());
        lockUserPort.lock(userId);
        clearProfileImagePort.clearProfileImage(userId);

        // 러닝 세션에 알린다 — 온보딩을 마친 사용자만
        publishCurrentProfile(userId);
    }

    private void publishCurrentProfile(UserId userId) {
        PlayerProfile profile = loadPlayerProfilesPort.loadProfiles(List.of(userId.value())).get(userId.value());
        if (profile != null) {
            publishUserChangedPort.publishChanged(userId, profile.nickname(), profile.profileImageKey());
        }
    }
}
