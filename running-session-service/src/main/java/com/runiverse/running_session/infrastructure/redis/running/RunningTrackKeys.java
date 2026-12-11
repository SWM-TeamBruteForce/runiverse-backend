package com.runiverse.running_session.infrastructure.redis.running;

import com.runiverse.running_session.domain.common.vo.UserId;

// 한 참가자의 러닝 데이터는 running-session:track:{방}:{사용자} 아래 모인다(D-118 1) — 뒷이름은 메인과 같다.
// 좌표 스트림은 뒷이름이 없다
final class RunningTrackKeys {

    private static final String PREFIX = "running-session:track:";

    private RunningTrackKeys() {
    }

    static String of(Long runningRoomId, UserId userId) {
        return PREFIX + runningRoomId + ":" + userId.value();
    }

    static String of(Long runningRoomId, UserId userId, String suffix) {
        return of(runningRoomId, userId) + ":" + suffix;
    }
}
