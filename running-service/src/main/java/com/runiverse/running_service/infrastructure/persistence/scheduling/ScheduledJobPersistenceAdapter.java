package com.runiverse.running_service.infrastructure.persistence.scheduling;

import com.runiverse.running_service.application.common.port.out.CancelScheduledJobsPort;
import com.runiverse.running_service.application.scheduling.port.out.CountStuckJobsPort;
import com.runiverse.running_service.application.scheduling.port.out.LoadOverdueJobsPort;
import com.runiverse.running_service.application.scheduling.port.out.LoadPendingJobsPort;
import com.runiverse.running_service.application.scheduling.port.out.RecordJobFailurePort;
import com.runiverse.running_service.application.scheduling.port.out.LockScheduledJobPort;
import com.runiverse.running_service.application.scheduling.port.out.SaveScheduledJobPort;
import com.runiverse.running_service.application.scheduling.port.out.UpdateScheduledJobPort;
import com.runiverse.running_service.domain.scheduling.ScheduledJob;
import com.runiverse.running_service.domain.scheduling.vo.JobTarget;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobId;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Component
@RequiredArgsConstructor
public class ScheduledJobPersistenceAdapter implements SaveScheduledJobPort,
        LoadPendingJobsPort, LockScheduledJobPort, UpdateScheduledJobPort, LoadOverdueJobsPort, RecordJobFailurePort,
        CountStuckJobsPort, CancelScheduledJobsPort {

    private final EntityManager entityManager;

    @Override
    public ScheduledJob save(ScheduledJob job) {
        if (!job.isNew()) {
            throw new IllegalStateException("이미 저장된 예약이다 — 발화 처리는 별도 포트로 한다");
        }
        JobTarget target = job.getTarget();
        // 바로 INSERT를 치면 UNIQUE 위반이 대상 생성 트랜잭션까지 끌고 죽는다.
        // 이미 있으면 그 예약을 그대로 쓴다
        return findBy(target).orElseGet(() -> {
            ScheduledJobJpaEntity entity = ScheduledJobJpaEntity.create(
                    target.type(), target.id(), job.getExecuteAt());
            entityManager.persist(entity);
            // 타이머를 걸려면 ID가 필요하다 — 커밋까지 기다리지 않고 여기서 채운다
            entityManager.flush();
            return toDomain(entity);
        });
    }

    @Override
    public ScheduledJob saveRetry(ScheduledJob job) {
        if (!job.isNew()) {
            throw new IllegalStateException("이미 저장된 예약이다 — 다시 걸기는 새 예약으로 넣는다");
        }
        JobTarget target = job.getTarget();
        ScheduledJobJpaEntity entity = ScheduledJobJpaEntity.create(
                target.type(), target.id(), job.getExecuteAt());
        entityManager.persist(entity);
        // 커밋 뒤 타이머를 새 ID로 건다 — 여기서 채운다
        entityManager.flush();
        return toDomain(entity);
    }

    @Override
    public List<ScheduledJob> loadPending() {
        return entityManager.createQuery("""
                        SELECT job
                        FROM ScheduledJobJpaEntity job
                        WHERE job.sent = FALSE
                        ORDER BY job.executeAt ASC
                        """, ScheduledJobJpaEntity.class)
                .getResultList().stream()
                .map(ScheduledJobPersistenceAdapter::toDomain)
                .toList();
    }

    @Override
    public Optional<ScheduledJob> lockById(ScheduledJobId scheduledJobId) {
        return Optional.ofNullable(entityManager.find(
                        ScheduledJobJpaEntity.class, scheduledJobId.value(),
                        LockModeType.PESSIMISTIC_WRITE))
                .map(ScheduledJobPersistenceAdapter::toDomain);
    }

    @Override
    public void update(ScheduledJob job) {
        Long jobId = job.getScheduledJobId()
                .orElseThrow(() -> new IllegalStateException("저장되지 않은 예약은 갱신할 수 없다"))
                .value();
        // 영속 상태로 올려두면 더티 체킹이 UPDATE를 만든다
        ScheduledJobJpaEntity entity = entityManager.find(ScheduledJobJpaEntity.class, jobId);
        entity.changeSent(job.isSent(), job.getSentAt().orElse(null));
    }

    // 다시 건 예약이 있으면 행이 여럿이다 — 처음 예약 여부만 보므로 어느 행이든 같다
    // 미실행 인덱스(is_sent, execute_at)를 탄다 — 멈춘 예약은 실패 수로 거른다
    @Override
    public List<ScheduledJob> loadOverdue(LocalDateTime executeBefore, int maxFailures, int limit) {
        return entityManager.createQuery("""
                        SELECT job
                        FROM ScheduledJobJpaEntity job
                        WHERE job.sent = FALSE AND job.executeAt < :executeBefore AND job.failedAttempts < :maxFailures
                        ORDER BY job.executeAt ASC
                        """, ScheduledJobJpaEntity.class)
                .setParameter("executeBefore", executeBefore)
                .setParameter("maxFailures", maxFailures)
                .setMaxResults(limit)
                .getResultList().stream()
                .map(ScheduledJobPersistenceAdapter::toDomain)
                .toList();
    }

    // 실행 핸들러의 트랜잭션은 이미 롤백됐다 — 실패 수만 자기 트랜잭션으로 올린다. 인스턴스 여럿이 함께 올려도 한 문장이라 빠지지 않는다
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int recordFailure(ScheduledJobId scheduledJobId) {
        // 올린 행은 이 트랜잭션이 잠그고 있어 바로 읽은 값이 올린 뒤 값이다
        entityManager.createNativeQuery("""
                        UPDATE scheduled_jobs SET failed_attempts = failed_attempts + 1
                        WHERE scheduled_job_id = :id
                        """)
                .setParameter("id", scheduledJobId.value())
                .executeUpdate();
        return ((Number) entityManager.createNativeQuery("""
                        SELECT failed_attempts FROM scheduled_jobs WHERE scheduled_job_id = :id
                        """)
                .setParameter("id", scheduledJobId.value())
                .getSingleResult()).intValue();
    }

    @Override
    public long countStuck(int maxFailures) {
        return entityManager.createQuery("""
                        SELECT count(job)
                        FROM ScheduledJobJpaEntity job
                        WHERE job.sent = FALSE AND job.failedAttempts >= :maxFailures
                        """, Long.class)
                .setParameter("maxFailures", maxFailures)
                .getSingleResult();
    }

    // 실행이 그 행을 잠그고 있으면 기다렸다가 다시 본다 — 잠긴 행을 건너뛰면 그 실행이 뒤이어 돈다.
    // 종류를 거르지 않으면 같은 방의 리마인더까지 막는다
    @Override
    public void cancel(Set<ScheduledJobType> types, Long targetId, LocalDateTime cancelledAt) {
        entityManager.createQuery("""
                        UPDATE ScheduledJobJpaEntity job
                        SET job.sent = TRUE, job.sentAt = :cancelledAt
                        WHERE job.jobType IN :types AND job.targetId = :targetId AND job.sent = FALSE
                        """)
                .setParameter("cancelledAt", cancelledAt)
                .setParameter("types", types)
                .setParameter("targetId", String.valueOf(targetId))
                .executeUpdate();
    }

    private Optional<ScheduledJob> findBy(JobTarget target) {
        return entityManager.createQuery("""
                        SELECT job
                        FROM ScheduledJobJpaEntity job
                        WHERE job.jobType = :type AND job.targetId = :targetId
                        """, ScheduledJobJpaEntity.class)
                .setParameter("type", target.type())
                .setParameter("targetId", target.id())
                .setMaxResults(1)
                .getResultStream()
                .findFirst()
                .map(ScheduledJobPersistenceAdapter::toDomain);
    }

    private static ScheduledJob toDomain(ScheduledJobJpaEntity entity) {
        return ScheduledJob.builder()
                .scheduledJobId(entity.getScheduledJobId())
                .target(new JobTarget(entity.getJobType(), entity.getTargetId()))
                .executeAt(entity.getExecuteAt())
                .sent(entity.isSent())
                .sentAt(entity.getSentAt())
                .failedAttempts(entity.getFailedAttempts())
                .build();
    }
}
