package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.common.vo.UserId;

// 이 인스턴스의 방 명부 — 명부가 비거나 처음 차면 방 채널 구독을 끄고 켠다
public interface RunningRoomMembershipPort {

    void join(UserId userId, Long runningRoomId);

    void leave(UserId userId);
}
