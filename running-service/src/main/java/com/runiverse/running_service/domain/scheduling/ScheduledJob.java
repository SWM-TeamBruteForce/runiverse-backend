package com.runiverse.running_service.domain.scheduling;

import com.runiverse.running_service.domain.scheduling.exception.ExecuteAtRequiredException;
import com.runiverse.running_service.domain.scheduling.exception.InvalidFailedAttemptsException;
import com.runiverse.running_service.domain.scheduling.exception.InvalidJobTargetException;
import com.runiverse.running_service.domain.scheduling.exception.InvalidSentAtException;
import com.runiverse.running_service.domain.scheduling.exception.ScheduledJobAlreadySentException;
import com.runiverse.running_service.domain.scheduling.vo.JobTarget;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobId;
import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobType;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.Optional;

// 정해진 시각에 한 번만 실행되는 예약. 무엇을 언제 할지만 알고 무엇을 하는지는 모른다 —
// 그건 타입별 유스케이스의 몫이다.
// 여러 인스턴스가 같은 예약을 메모리 타이머로 들고 있으므로, 실행 직전에 잠그고
// markSent()로 하나만 통과시킨다. 중복은 낭비가 아니라 이중화다
@Getter
public class ScheduledJob {

    private final Long scheduledJobId;
    private final JobTarget target;
    private final LocalDateTime executeAt;
    private boolean sent;
    private LocalDateTime sentAt;
    // 밀린 예약 다시 돌리기(D-128)가 실패를 센다 — 실행이 롤백되어도 남도록 따로 올린다
    private final int failedAttempts;

    @Builder
    private ScheduledJob(Long scheduledJobId, JobTarget target, LocalDateTime executeAt,
                         boolean sent, LocalDateTime sentAt, int failedAttempts) {
        if (target == null) {
            throw new InvalidJobTargetException();
        }
        if (executeAt == null) {
            throw new ExecuteAtRequiredException();
        }
        validateSentAt(sent, sentAt);
        if (failedAttempts < 0) {
            throw new InvalidFailedAttemptsException();
        }
        this.scheduledJobId = scheduledJobId;
        this.target = target;
        this.executeAt = executeAt;
        this.sent = sent;
        this.sentAt = sentAt;
        this.failedAttempts = failedAttempts;
    }

    public static ScheduledJob reserve(ScheduledJobType type, Long targetId,
                                       LocalDateTime executeAt) {
        return ScheduledJob.builder()
                .target(JobTarget.of(type, targetId))
                .executeAt(executeAt)
                .build();
    }

    // 실행 직전에 선점한다 — 잠그고 읽은 뒤에 부르지 않으면 두 인스턴스가 함께 통과한다.
    // 이미 발화한 예약이면 던져서 호출자가 빠지게 한다
    public void markSent(LocalDateTime sentAt) {
        if (sent) {
            throw new ScheduledJobAlreadySentException();
        }
        validateSentAt(true, sentAt);
        this.sent = true;
        this.sentAt = sentAt;
    }

    // 끝나지 않은 작업의 다음 시도를 새 예약으로 만든다 — 선점한 실행 안에서만 부른다.
    // 이 예약은 실행된 이력으로 남고 다음 시도는 새 행이다: 행마다 시각이 하나로 굳어 있어야
    // 같은 ID가 다른 시각으로 다시 오지 않는다(인스턴스마다 든 타이머가 ID로 걸린다)
    public ScheduledJob retryAt(LocalDateTime executeAt) {
        return ScheduledJob.builder()
                .target(target)
                .executeAt(executeAt)
                .build();
    }

    // 부팅 복구가 쓴다 — 이미 지난 예약은 타이머를 걸지 않고 즉시 실행한다
    public boolean isDue(LocalDateTime now) {
        return !now.isBefore(executeAt);
    }

    // 다시 돌려도 계속 실패해 멈춘 예약인가 — 사람이 볼 때까지 다시 돌리지 않는다
    public boolean isStuck(int maxFailures) {
        return !sent && failedAttempts >= maxFailures;
    }

    public boolean isNew() {
        return scheduledJobId == null;
    }

    public Optional<ScheduledJobId> getScheduledJobId() {
        return Optional.ofNullable(scheduledJobId).map(ScheduledJobId::new);
    }

    public Optional<LocalDateTime> getSentAt() {
        return Optional.ofNullable(sentAt);
    }

    // 발화 여부와 발화 시각은 짝이다 — 한쪽만 있는 행은 복원 단계에서 걸러낸다
    private static void validateSentAt(boolean sent, LocalDateTime sentAt) {
        if (sent != (sentAt != null)) {
            throw new InvalidSentAtException();
        }
    }
}
