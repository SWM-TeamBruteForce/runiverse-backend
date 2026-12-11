package com.runiverse.running_session.application.running.port.out;

// 같은 트랜잭션에서 잠금 없이 먼저 읽은 행을 비운다 — 남아 있으면 잠금 조회가 행은 잠그되 그 옛 객체를 돌려준다(D-83)
public interface ClearPersistenceContextPort {

    void flushAndClear();
}
