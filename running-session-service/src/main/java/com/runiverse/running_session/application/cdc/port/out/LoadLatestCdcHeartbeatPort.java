package com.runiverse.running_session.application.cdc.port.out;

import java.time.LocalDateTime;
import java.util.Optional;

public interface LoadLatestCdcHeartbeatPort {

    // 커넥터가 heartbeat 쿼리로 마지막에 쓴 시각(KST 벽시계) — 한 줄도 없으면 빈 값이다
    Optional<LocalDateTime> loadLatest();
}
