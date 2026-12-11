package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.common.vo.UserId;

import java.util.Optional;

// 이 인스턴스의 연결표 — 사용자마다 연결 하나
public interface RunningSessionPort {

    // 등록하고, 밀려난 이전 연결을 돌려준다
    Optional<RunningConnection> register(UserId userId, RunningConnection connection);

    // 표의 값이 그 연결일 때만 뺀다 — 새 연결이 가져간 자리는 건드리지 않는다
    boolean remove(UserId userId, RunningConnection connection);

    // 이 인스턴스가 들고 있는 그 사용자의 연결 — 다른 서버에 있으면 비어 있다
    Optional<RunningConnection> find(UserId userId);
}
