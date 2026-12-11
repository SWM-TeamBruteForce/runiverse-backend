package com.runiverse.running_service.infrastructure.persistence.scheduling;

import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobType;
import com.runiverse.running_service.infrastructure.persistence.common.BaseCreatedAtEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Check;
import org.hibernate.annotations.ColumnDefault;

import java.time.LocalDateTime;

// 도메인 테이블이 아니라 기전 테이블이다 — 무엇을 언제 실행할지만 담고 결과는 대상 테이블이 갖는다.
// 실행 후에도 지우지 않는다: 이력이 곧 "그 시각에 실제로 돌았는가"의 근거다.
// 세션에 넘긴 방의 러닝 예약은 돌리지 않고 실행됨으로 적는다(D-135) — sent_at이 execute_at보다 이르면 그 행이다
@Getter
@Entity
@Table(
        name = "scheduled_jobs",
        // 한 대상·종류·시각의 예약은 하나 — 인스턴스 여럿이 같은 예약을 넣으려 해도 DB가 막는다.
        // 끝나지 않은 작업을 다시 걸면 다음 시각으로 새 행이 생긴다(강제 종료, D-83)
        uniqueConstraints = @UniqueConstraint(
                name = "uk_scheduled_job", columnNames = {"job_type", "target_id", "execute_at"}),
        // 부팅 복구는 미실행분만 읽는다. is_sent가 선두라 끝난 대다수를 인덱스에서 배제한다
        indexes = @Index(name = "idx_scheduled_job_pending", columnList = "is_sent, execute_at")
)
@Check(name = "ck_scheduled_job_type",
        constraints = "job_type in ('MATCH_CLOSE', 'RUNNING_REMINDER', 'RUNNING_READY', "
                + "'RUNNING_START', 'RUNNING_FORCE_FINISH')")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ScheduledJobJpaEntity extends BaseCreatedAtEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "scheduled_job_id")
    private Long scheduledJobId;
    @Enumerated(EnumType.STRING)
    @Column(name = "job_type", length = 50, nullable = false, updatable = false)
    private ScheduledJobType jobType;
    // 타입마다 가리키는 테이블이 달라 FK를 걸지 않는다
    @Column(name = "target_id", length = 100, nullable = false, updatable = false)
    private String targetId;
    // 오프셋을 바꾸면 아직 실행되지 않은 행의 이 값을 함께 옮겨야 한다 — 계산값을 굳힌 대가다
    @Column(name = "execute_at", nullable = false)
    private LocalDateTime executeAt;
    @Column(name = "is_sent", nullable = false)
    private boolean sent;
    // execute_at과의 차이가 곧 지연이라 운영 지표로 쓴다
    @Column(name = "sent_at")
    private LocalDateTime sentAt;
    // 밀린 예약 다시 돌리기가 센 실패 수(D-128) — 기본값이 있어야 이미 있는 행에 칸을 더할 수 있다
    @ColumnDefault("0")
    @Column(name = "failed_attempts", nullable = false)
    private int failedAttempts;

    private ScheduledJobJpaEntity(ScheduledJobType jobType, String targetId,
                                  LocalDateTime executeAt) {
        this.jobType = jobType;
        this.targetId = targetId;
        this.executeAt = executeAt;
    }

    public static ScheduledJobJpaEntity create(ScheduledJobType jobType, String targetId,
                                               LocalDateTime executeAt) {
        return new ScheduledJobJpaEntity(jobType, targetId, executeAt);
    }

    // 선점 결과를 되받는다 — 도메인이 짝을 검증했으므로 여기서는 다시 보지 않는다.
    // 실행 시각은 바꾸지 않는다: 다시 걸기는 새 행이다
    public void changeSent(boolean sent, LocalDateTime sentAt) {
        this.sent = sent;
        this.sentAt = sentAt;
    }

}
