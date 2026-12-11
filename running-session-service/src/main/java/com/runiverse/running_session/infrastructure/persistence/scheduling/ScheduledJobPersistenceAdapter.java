package com.runiverse.running_session.infrastructure.persistence.scheduling;

import com.runiverse.running_session.application.scheduling.port.out.LoadOverdueJobsPort;
import com.runiverse.running_session.application.scheduling.port.out.LoadPendingJobsPort;
import com.runiverse.running_session.application.scheduling.port.out.LockScheduledJobPort;
import com.runiverse.running_session.application.scheduling.port.out.SaveScheduledJobPort;
import com.runiverse.running_session.application.scheduling.port.out.UpdateScheduledJobPort;
import com.runiverse.running_session.domain.scheduling.ScheduledJob;
import com.runiverse.running_session.domain.scheduling.vo.JobTarget;
import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobId;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

// 메인 어댑터와 같은 일을 하되 처음 예약은 '없을 때만 넣기'다 — 방 확정을 두 번 받아도(D-71)
// UNIQUE 위반으로 확정 트랜잭션이 죽지 않는다
@Component
@RequiredArgsConstructor
public class ScheduledJobPersistenceAdapter implements SaveScheduledJobPort,
        LoadPendingJobsPort, LoadOverdueJobsPort, LockScheduledJobPort, UpdateScheduledJobPort {

    private static final String INSERT_IF_ABSENT = """
            INSERT INTO scheduled_jobs (job_type, target_id, execute_at, is_sent, created_at)
            VALUES (:jobType, :targetId, :executeAt, false, :now)
            ON CONFLICT ON CONSTRAINT uk_scheduled_job DO NOTHING
            RETURNING scheduled_job_id
            """;

    private final EntityManager entityManager;

    @Override
    public ScheduledJob save(ScheduledJob job) {
        if (!job.isNew()) {
            throw new IllegalStateException("이미 저장된 예약이다 — 발화 처리는 별도 포트로 한다");
        }
        JobTarget target = job.getTarget();
        // 타이머를 걸려면 ID가 필요하다 — 넣었으면 RETURNING으로, 이미 있으면 그 행을 읽어 채운다
        Optional<Long> inserted = entityManager.createNativeQuery(INSERT_IF_ABSENT, Long.class)
                .setParameter("jobType", target.type().name())
                .setParameter("targetId", target.id())
                .setParameter("executeAt", job.getExecuteAt())
                .setParameter("now", LocalDateTime.now())
                .getResultStream()
                .map(Long.class::cast)
                .findFirst();
        return inserted
                .map(id -> ScheduledJob.builder()
                        .scheduledJobId(id)
                        .target(target)
                        .executeAt(job.getExecuteAt())
                        .build())
                .orElseGet(() -> findBy(target, job.getExecuteAt()));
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
    public List<ScheduledJob> loadOverdue(LocalDateTime dueBefore, int limit) {
        return entityManager.createQuery("""
                        SELECT job
                        FROM ScheduledJobJpaEntity job
                        WHERE job.sent = FALSE AND job.executeAt < :dueBefore
                        ORDER BY job.executeAt ASC
                        """, ScheduledJobJpaEntity.class)
                .setParameter("dueBefore", dueBefore)
                .setMaxResults(limit)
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

    // 넣기가 충돌했다 — 같은 (종류, 대상, 시각)의 행은 UNIQUE로 하나다
    private ScheduledJob findBy(JobTarget target, LocalDateTime executeAt) {
        return toDomain(entityManager.createQuery("""
                        SELECT job
                        FROM ScheduledJobJpaEntity job
                        WHERE job.jobType = :type AND job.targetId = :targetId AND job.executeAt = :executeAt
                        """, ScheduledJobJpaEntity.class)
                .setParameter("type", target.type())
                .setParameter("targetId", target.id())
                .setParameter("executeAt", executeAt)
                .getSingleResult());
    }

    private static ScheduledJob toDomain(ScheduledJobJpaEntity entity) {
        return ScheduledJob.builder()
                .scheduledJobId(entity.getScheduledJobId())
                .target(new JobTarget(entity.getJobType(), entity.getTargetId()))
                .executeAt(entity.getExecuteAt())
                .sent(entity.isSent())
                .sentAt(entity.getSentAt())
                .build();
    }
}
