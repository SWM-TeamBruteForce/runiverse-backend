package com.runiverse.running_service.application.user.port.out;

import com.runiverse.running_service.domain.common.vo.UserId;

// 사용자 변경(api-spec 14-2)을 러닝 세션에 알린다 — 부르는 트랜잭션과 함께 커밋된다(아웃박스).
// 바뀐 칸이 아니라 지금 상태 전체(닉네임 · 사진 key)를 싣는다. 사진이 없으면 profileImageKey는 null.
// 탈퇴 끝은 publishDeleted — 계정을 지우는 트랜잭션에서 한 번 쓴다(D-72)
public interface PublishUserChangedPort {

    void publishChanged(UserId userId, String nickname, String profileImageKey);

    // 탈퇴 끝 — 프로필 없이 deleted만 싣는다. 세션은 그 사용자 소켓을 닫는다
    void publishDeleted(UserId userId);
}
