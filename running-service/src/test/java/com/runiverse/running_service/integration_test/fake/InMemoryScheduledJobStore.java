package com.runiverse.running_service.integration_test.fake;

import com.runiverse.running_service.application.scheduling.port.out.LoadPendingJobsPort;
import com.runiverse.running_service.application.scheduling.port.out.LockScheduledJobPort;
import com.runiverse.running_service.application.scheduling.port.out.SaveScheduledJobPort;
import com.runiverse.running_service.application.scheduling.port.out.UpdateScheduledJobPort;
import com.runiverse.running_service.domain.scheduling.ScheduledJob;
import com.runiverse.running_service.domain.scheduling.vo.JobTarget;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobId;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobType;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

// ScheduledJobPersistenceAdapter를 대신한다 — bigserial ID를 채우고,
// 읽을 때마다 분리된 객체를 준다(저장본을 그대로 주면 update()를 빼먹어도 통과한다)
public class InMemoryScheduledJobStore implements SaveScheduledJobPort, LoadPendingJobsPort,
        LockScheduledJobPort, UpdateScheduledJobPort {

    private final Map<Long, ScheduledJob> jobs = new LinkedHashMap<>();
    private long nextJobId = 1L;

    @Override
    public ScheduledJob save(ScheduledJob job) {
        if (!job.isNew()) {
            throw new IllegalStateException("이미 저장된 예약이다 — 발화 처리는 별도 포트로 한다");
        }
        // 실제 어댑터처럼 같은 대상의 예약을 먼저 본다 — 이미 있으면 그 예약을 쓴다
        Optional<ScheduledJob> existing = findBy(job.getTarget());
        if (existing.isPresent()) {
            return existing.get();
        }
        return insert(job);
    }

    @Override
    public ScheduledJob saveRetry(ScheduledJob job) {
        if (!job.isNew()) {
            throw new IllegalStateException("이미 저장된 예약이다 — 다시 걸기는 새 예약으로 넣는다");
        }
        return insert(job);
    }

    // UNIQUE (job_type, target_id, execute_at)를 흉내 낸다 — 어기면 DB처럼 실패한다
    private ScheduledJob insert(ScheduledJob job) {
        boolean duplicated = jobs.values().stream()
                .anyMatch(stored -> stored.getTarget().equals(job.getTarget())
                        && stored.getExecuteAt().equals(job.getExecuteAt()));
        if (duplicated) {
            throw new IllegalStateException("UNIQUE (job_type, target_id, execute_at) 위반");
        }
        long id = nextJobId++;
        ScheduledJob saved = ScheduledJob.builder()
                .scheduledJobId(id)
                .target(job.getTarget())
                .executeAt(job.getExecuteAt())
                .build();
        jobs.put(id, saved);
        return copy(saved);
    }

    @Override
    public List<ScheduledJob> loadPending() {
        return jobs.values().stream()
                .filter(job -> !job.isSent())
                .sorted(Comparator.comparing(ScheduledJob::getExecuteAt))
                .map(InMemoryScheduledJobStore::copy)
                .toList();
    }

    @Override
    public Optional<ScheduledJob> lockById(ScheduledJobId scheduledJobId) {
        return Optional.ofNullable(jobs.get(scheduledJobId.value()))
                .map(InMemoryScheduledJobStore::copy);
    }

    @Override
    public void update(ScheduledJob job) {
        long id = job.getScheduledJobId()
                .orElseThrow(() -> new IllegalStateException("저장되지 않은 예약은 갱신할 수 없다"))
                .value();
        if (!jobs.containsKey(id)) {
            throw new IllegalStateException("없는 예약은 갱신할 수 없다");
        }
        jobs.put(id, copy(job));
    }

    // 검증 전용 — 다시 건 예약이 있으면 가장 나중 행(지금 살아 있는 시도)을 준다
    public Optional<ScheduledJob> findBy(ScheduledJobType type, Long targetId) {
        return findBy(JobTarget.of(type, targetId)).map(InMemoryScheduledJobStore::copy);
    }

    // 검증 전용 — 대상의 모든 행을 넣은 순서로 준다
    public List<ScheduledJob> findAllBy(ScheduledJobType type, Long targetId) {
        JobTarget target = JobTarget.of(type, targetId);
        return jobs.values().stream()
                .filter(job -> job.getTarget().equals(target))
                .map(InMemoryScheduledJobStore::copy)
                .toList();
    }

    // 검증 전용 — 시각을 기다리지 않도록 행의 execute_at을 옮긴다(E2E의 UPDATE와 같다)
    public void moveExecuteAt(ScheduledJobId scheduledJobId, LocalDateTime executeAt) {
        ScheduledJob job = jobs.get(scheduledJobId.value());
        jobs.put(scheduledJobId.value(), ScheduledJob.builder()
                .scheduledJobId(scheduledJobId.value())
                .target(job.getTarget())
                .executeAt(executeAt)
                .sent(job.isSent())
                .sentAt(job.getSentAt().orElse(null))
                .build());
    }

    public int jobCount() {
        return jobs.size();
    }

    private Optional<ScheduledJob> findBy(JobTarget target) {
        return jobs.values().stream()
                .filter(job -> job.getTarget().equals(target))
                .reduce((first, second) -> second);
    }

    private static ScheduledJob copy(ScheduledJob job) {
        return ScheduledJob.builder()
                .scheduledJobId(job.getScheduledJobId().map(ScheduledJobId::value).orElse(null))
                .target(job.getTarget())
                .executeAt(job.getExecuteAt())
                .sent(job.isSent())
                .sentAt(job.getSentAt().orElse(null))
                .build();
    }
}
