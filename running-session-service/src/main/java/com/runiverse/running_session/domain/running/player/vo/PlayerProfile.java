package com.runiverse.running_session.domain.running.player.vo;

import com.runiverse.running_session.domain.running.player.exception.InvalidPlayerProfileException;

import java.util.Optional;

// 진행 중 참가자의 프로필 사본(D-97) — 닉네임 형식 규칙은 메인이 지키고 세션은 다시 거르지 않는다.
// 칼럼(nickname 16 · profile_image_key 255)에 들어가는지만 본다. 사진 key는 주소가 아니다 — 보낼 때 세션이 서명한다
public record PlayerProfile(String nickname, String profileImageKey) {

    private static final int MAX_NICKNAME_LENGTH = 16;
    private static final int MAX_IMAGE_KEY_LENGTH = 255;

    public PlayerProfile {
        if (nickname == null || nickname.isBlank() || nickname.length() > MAX_NICKNAME_LENGTH) {
            throw new InvalidPlayerProfileException();
        }
        if (profileImageKey != null
                && (profileImageKey.isBlank() || profileImageKey.length() > MAX_IMAGE_KEY_LENGTH)) {
            throw new InvalidPlayerProfileException();
        }
    }

    public Optional<String> getProfileImageKey() {
        return Optional.ofNullable(profileImageKey);
    }
}
