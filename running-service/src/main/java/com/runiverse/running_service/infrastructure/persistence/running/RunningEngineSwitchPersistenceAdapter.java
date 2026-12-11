package com.runiverse.running_service.infrastructure.persistence.running;

import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.runiverse.running_service.domain.running.engine.vo.RunningEngine;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

// 엔진 스위치를 읽는다 — 부르는 트랜잭션(마감 · 혼자 달리기 생성) 안에서 읽어 그 방이 어느 엔진으로 갔는지가 DB와 맞는다.
// 잠그지 않는다 — 값은 진행 중 방이 0일 때만 바꾼다(migration 「진행 중 방과 되돌리기」)
@Component
@RequiredArgsConstructor
public class RunningEngineSwitchPersistenceAdapter implements LoadRunningEnginePort {

    private final EntityManager entityManager;

    @Override
    public RunningEngine load() {
        RunningEngineSwitchJpaEntity row = entityManager.find(RunningEngineSwitchJpaEntity.class,
                RunningEngineSwitchJpaEntity.SINGLE_ROW_ID);
        return row == null ? RunningEngine.LEGACY : row.getEngine();
    }
}
