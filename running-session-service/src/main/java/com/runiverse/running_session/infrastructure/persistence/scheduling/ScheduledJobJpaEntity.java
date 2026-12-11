package com.runiverse.running_session.infrastructure.persistence.scheduling;

import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;
import com.runiverse.running_session.infrastructure.persistence.common.BaseCreatedAtEntity;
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

import java.time.LocalDateTime;

// 메인 scheduled_jobs와 칼럼 · UNIQUE가 같다(erd 7장). 도메인 테이블이 아니라 기전 테이블이다 —
// 무엇을 언제 실행할지만 담고 결과는 대상 테이블이 갖는다. 실행 후에도 지우지 않는다.
// 방 확정을 넣는 트랜잭션에서 매칭 · 초대 방에만 건다(솔로는 예약 없음)
@Getter
@Entity
@Table(
        name = "scheduled_jobs",
        // 한 대상·종류·시각의 예약은 하나 — 같은 확정을 두 번 받아도 DB가 막는다.
        // 끝나지 않은 작업을 다시 걸면 다음 시각으로 새 행이 생긴다(강제 종료, D-83)
        uniqueConstraints = @UniqueConstraint(
                name = "uk_scheduled_job", columnNames = {"job_type", "target_id", "execute_at"}),
        // 부팅 복구는 미실행분만 읽는다. is_sent가 선두라 끝난 대다수를 인덱스에서 배제한다
        indexes = @Index(name = "idx_scheduled_job_pending", columnList = "is_sent, execute_at")
)
@Check(name = "ck_scheduled_job_type",
        constraints = "job_type in ('RUNNING_READY', 'RUNNING_START', 'RUNNING_FORCE_FINISH')")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ScheduledJobJpaEntity extends BaseCreatedAtEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "scheduled_job_id")
    private Long scheduledJobId;
    @Enumerated(EnumType.STRING)
    @Column(name = "job_type", length = 50, nullable = false, updatable = false)
    private ScheduledJobType jobType;
    // 타입마다 가리키는 테이블이 달라 FK를 걸지 않는다 — 지금 셋은 모두 running_room_id다
    @Column(name = "target_id", length = 100, nullable = false, updatable = false)
    private String targetId;
    @Column(name = "execute_at", nullable = false)
    private LocalDateTime executeAt;
    @Column(name = "is_sent", nullable = false)
    private boolean sent;
    // execute_at과의 차이가 곧 지연이라 운영 지표로 쓴다
    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    private ScheduledJobJpaEntity(ScheduledJobType jobType, String targetId, LocalDateTime executeAt) {
        this.jobType = jobType;
        this.targetId = targetId;
        this.executeAt = executeAt;
    }

    public static ScheduledJobJpaEntity create(ScheduledJobType jobType, String targetId,
                                               LocalDateTime executeAt) {
        return new ScheduledJobJpaEntity(jobType, targetId, executeAt);
    }

    // 실행 선점(RunScheduledJobHandler) — 잠근 행에만 부른다
    public void changeSent(boolean sent, LocalDateTime sentAt) {
        this.sent = sent;
        this.sentAt = sentAt;
    }
}
