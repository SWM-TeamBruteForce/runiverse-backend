package com.runiverse.running_service.infrastructure.persistence.saga;

import com.runiverse.running_service.application.saga.port.out.CountStalledSagaInstancesPort;
import com.runiverse.running_service.application.saga.port.out.LoadDueSagaInstancesPort;
import com.runiverse.running_service.application.saga.port.out.LockSagaInstancePort;
import com.runiverse.running_service.application.saga.port.out.SaveSagaInstancePort;
import com.runiverse.running_service.application.saga.port.out.UpdateSagaInstancePort;
import com.runiverse.running_service.application.user.port.out.CheckAccountDeletingPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.saga.SagaInstance;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
@RequiredArgsConstructor
public class SagaInstancePersistenceAdapter implements SaveSagaInstancePort, LockSagaInstancePort,
        UpdateSagaInstancePort, CheckAccountDeletingPort, LoadDueSagaInstancesPort, CountStalledSagaInstancesPort {

    private final EntityManager entityManager;

    @Override
    public void save(SagaInstance sagaInstance) {
        entityManager.persist(SagaInstanceJpaEntity.from(sagaInstance));
    }

    // 행 잠금 — 정리 완료 받기와 다시 보내기가 같은 줄을 함께 바꾸지 않는다
    @Override
    public Optional<SagaInstance> lockById(UUID sagaId) {
        return Optional.ofNullable(entityManager.find(SagaInstanceJpaEntity.class, sagaId,
                        LockModeType.PESSIMISTIC_WRITE))
                .map(SagaInstanceJpaEntity::toDomain);
    }

    // 잠가 읽은 줄은 영속성 컨텍스트에 있어 find가 DB를 다시 타지 않는다 — 고친 칸은 커밋 때 쓰인다
    @Override
    public void update(SagaInstance sagaInstance) {
        SagaInstanceJpaEntity entity = entityManager.find(SagaInstanceJpaEntity.class, sagaInstance.getSagaId());
        if (entity == null) {
            throw new IllegalStateException("고칠 saga가 없다 - sagaId=" + sagaInstance.getSagaId());
        }
        entity.update(sagaInstance);
    }

    // 끝나지 않은 탈퇴 saga가 있으면 탈퇴 처리 중이다. 종류 · 상태를 리터럴로 써야 부분 유니크 인덱스(WHERE state = 'PENDING')를
    // 탄다 — 파라미터로 넘기면 범용 실행 계획이 인덱스 조건을 증명하지 못한다(erd 「6. 인덱스」 running_players.(status, start_at))
    @Override
    public boolean isDeleting(UserId userId) {
        return !entityManager.createNativeQuery("""
                        SELECT 1 FROM saga_instances
                        WHERE saga_type = 'ACCOUNT_DELETION' AND target_id = :targetId AND state = 'PENDING'
                        LIMIT 1
                        """)
                .setParameter("targetId", userId.value().toString())
                .getResultList()
                .isEmpty();
    }

    // 다시 보낼 탈퇴 saga — 상태를 리터럴로 써 끝나지 않은 줄만 담은 부분 인덱스를 탄다(isDeleting과 같은 까닭)
    @Override
    @SuppressWarnings("unchecked")
    public List<SagaInstance> loadDueAccountDeletions(LocalDateTime now, int limit) {
        List<SagaInstanceJpaEntity> rows = entityManager.createNativeQuery("""
                        SELECT * FROM saga_instances
                        WHERE saga_type = 'ACCOUNT_DELETION' AND state = 'PENDING' AND next_retry_at <= :now
                        ORDER BY next_retry_at
                        LIMIT :limit
                        """, SagaInstanceJpaEntity.class)
                .setParameter("now", now)
                .setParameter("limit", limit)
                .getResultList();
        return rows.stream().map(SagaInstanceJpaEntity::toDomain).toList();
    }

    @Override
    public long countAccountDeletionsCreatedBefore(LocalDateTime createdBefore) {
        return ((Number) entityManager.createNativeQuery("""
                        SELECT count(*) FROM saga_instances
                        WHERE saga_type = 'ACCOUNT_DELETION' AND state = 'PENDING' AND created_at <= :createdBefore
                        """)
                .setParameter("createdBefore", createdBefore)
                .getSingleResult()).longValue();
    }
}
