package com.runiverse.running_service.infrastructure.persistence.common;

import com.runiverse.running_service.application.common.port.out.ClearPersistenceContextPort;
import com.runiverse.running_service.application.common.port.out.FlushPendingChangesPort;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class PersistenceContextAdapter implements FlushPendingChangesPort, ClearPersistenceContextPort {

    private final EntityManager entityManager;

    @Override
    public void flushPendingChanges() {
        entityManager.flush();
    }

    // 비우기 전에 쓴다 — 쓰지 않은 변경은 비우면 사라진다
    @Override
    public void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}
