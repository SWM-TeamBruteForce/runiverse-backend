package com.runiverse.running_session.infrastructure.persistence.common;

import com.runiverse.running_session.application.running.port.out.ClearPersistenceContextPort;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class ClearPersistenceContextAdapter implements ClearPersistenceContextPort {

    private final EntityManager entityManager;

    // 비우기 전에 내보낸다 — 같은 트랜잭션에서 바꾼 행(예약 선점 등)이 사라지지 않게
    @Override
    public void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}
