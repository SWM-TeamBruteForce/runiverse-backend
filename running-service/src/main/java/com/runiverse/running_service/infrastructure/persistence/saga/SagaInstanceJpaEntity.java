package com.runiverse.running_service.infrastructure.persistence.saga;

import com.runiverse.running_service.domain.saga.SagaInstance;
import com.runiverse.running_service.domain.saga.vo.SagaState;
import com.runiverse.running_service.domain.saga.vo.SagaType;
import com.runiverse.running_service.infrastructure.persistence.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Check;

import java.time.LocalDateTime;
import java.util.UUID;

// 서비스 사이 saga 진행표(D-89) — 메인이 지휘자라 메인 DB에만 있다. 지금 종류는 탈퇴 하나다.
// 끝나지 않은 건은 (saga_type, target_id)마다 하나다 — 부분 유니크 인덱스(WHERE state = 'PENDING')라 @Index로 쓰지 못하고
// 배포 SQL · E2E SQL(e2e_test/sql/main-cdc.sql)이 만든다
@Getter
@Entity
@Table(name = "saga_instances")
@Check(name = "ck_saga_instance_type", constraints = "saga_type in ('ACCOUNT_DELETION')")
@Check(name = "ck_saga_instance_state", constraints = "state in ('PENDING', 'COMPLETED')")
@Check(name = "ck_saga_instance_attempts", constraints = "attempts >= 1")
// 다시 보낼 시각은 정리 대기일 때만 있다 — 도메인 규칙과 같다
@Check(name = "ck_saga_instance_next_retry",
        constraints = "(state = 'PENDING') = (next_retry_at IS NOT NULL)")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SagaInstanceJpaEntity extends BaseTimeEntity {

    // DB가 매기지 않는다 — 앱이 정한 UUIDv7. 정리 요청 · 완료 본문의 saga_id다
    @Id
    @Column(name = "saga_id", nullable = false, updatable = false)
    private UUID sagaId;

    @Enumerated(EnumType.STRING)
    @Column(name = "saga_type", nullable = false, updatable = false, length = 50)
    private SagaType sagaType;

    // 대상 — 종류마다 ID 타입이 달라 문자열이다(탈퇴는 user_id)
    @Column(name = "target_id", nullable = false, updatable = false, length = 64)
    private String targetId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 20)
    private SagaState state;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "next_retry_at")
    private LocalDateTime nextRetryAt;

    @Column(name = "last_error", length = 500)
    private String lastError;

    private SagaInstanceJpaEntity(SagaInstance saga) {
        this.sagaId = saga.getSagaId();
        this.sagaType = saga.getType();
        this.targetId = saga.getTargetId();
        this.state = saga.getState();
        this.attempts = saga.getAttempts();
        this.nextRetryAt = saga.getNextRetryAt().orElse(null);
        this.lastError = saga.getLastError().orElse(null);
    }

    public static SagaInstanceJpaEntity from(SagaInstance saga) {
        return new SagaInstanceJpaEntity(saga);
    }

    public SagaInstance toDomain() {
        return SagaInstance.builder()
                .sagaId(sagaId)
                .type(sagaType)
                .targetId(targetId)
                .state(state)
                .attempts(attempts)
                .nextRetryAt(nextRetryAt)
                .lastError(lastError)
                .build();
    }

    // 바뀌는 칸만 옮긴다 — ID · 종류 · 대상은 고치지 않는다
    public void update(SagaInstance saga) {
        this.state = saga.getState();
        this.attempts = saga.getAttempts();
        this.nextRetryAt = saga.getNextRetryAt().orElse(null);
        this.lastError = saga.getLastError().orElse(null);
    }
}
