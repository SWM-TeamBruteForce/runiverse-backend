package com.runiverse.running_session.infrastructure.persistence.running;

import com.runiverse.running_session.application.running.common.ComboRoutes;
import com.runiverse.running_session.application.running.port.out.CreateRunningCombosPort;
import com.runiverse.running_session.domain.running.combo.RunningCombo;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@RequiredArgsConstructor
public class RunningComboPersistenceAdapter implements CreateRunningCombosPort {

    // hibernate.jdbc.batch_size와 맞춰야 실제로 묶여 나간다
    private static final int BATCH_SIZE = 100;
    private final EntityManager entityManager;

    @Override
    public void createAll(List<RunningCombo> combos) {
        int persisted = 0;
        for (RunningCombo combo : combos) {
            // 방 프록시 — 실제 SELECT 없이 FK 값만 쓴다. clear 뒤에도 다시 얻도록 매번 받는다
            RunningRoomJpaEntity room = entityManager.getReference(
                    RunningRoomJpaEntity.class, combo.getRunningRoomId().value());
            entityManager.persist(RunningComboJpaEntity.create(
                    room,
                    combo.getFirstUserId().value(),
                    combo.getSecondUserId().value(),
                    combo.getSegmentNumber().value(),
                    combo.getComboCount().value(),
                    ComboRoutes.encode(combo.getFirstRoute()),
                    ComboRoutes.encode(combo.getSecondRoute()),
                    combo.getPeriod().startAt(),
                    combo.getPeriod().endAt()));
            if (++persisted % BATCH_SIZE == 0) {
                entityManager.flush();
                entityManager.clear();
            }
        }
    }
}
