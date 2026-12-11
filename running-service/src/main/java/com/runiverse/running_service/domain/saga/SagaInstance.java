package com.runiverse.running_service.domain.saga;

import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.saga.exception.InvalidSagaAttemptsException;
import com.runiverse.running_service.domain.saga.exception.InvalidSagaStateException;
import com.runiverse.running_service.domain.saga.exception.InvalidSagaTargetException;
import com.runiverse.running_service.domain.saga.exception.SagaIdRequiredException;
import com.runiverse.running_service.domain.saga.vo.SagaRetryBackoff;
import com.runiverse.running_service.domain.saga.vo.SagaState;
import com.runiverse.running_service.domain.saga.vo.SagaType;
import lombok.Builder;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

// 메인이 지휘하는 saga 한 건의 진행표(D-89). saga ID는 서비스 사이 상관 키라 다시 보내도 같다.
// 끝나지 않은 건은 (종류, 대상)마다 하나다 — 저장소의 부분 유일 인덱스가 마지막 그물이다
@Getter
public class SagaInstance {

    private final UUID sagaId;
    private final SagaType type;
    private final String targetId;
    private SagaState state;
    private int attempts;                 // 요청을 쓴 횟수 — 처음 한 번 포함
    private LocalDateTime nextRetryAt;    // 정리 대기일 때만 있다
    private String lastError;

    @Builder
    private SagaInstance(UUID sagaId, SagaType type, String targetId, SagaState state, int attempts,
                         LocalDateTime nextRetryAt, String lastError) {
        if (sagaId == null) {
            throw new SagaIdRequiredException();
        }
        if (type == null || targetId == null || targetId.isBlank()) {
            throw new InvalidSagaTargetException();
        }
        if (state == null || state.isPending() != (nextRetryAt != null)) {
            throw new InvalidSagaStateException();
        }
        if (attempts < 1) {
            throw new InvalidSagaAttemptsException();
        }
        this.sagaId = sagaId;
        this.type = type;
        this.targetId = targetId;
        this.state = state;
        this.attempts = attempts;
        this.nextRetryAt = nextRetryAt;
        this.lastError = lastError;
    }

    // 탈퇴 접수 — 정리 요청을 처음 쓰는 순간이라 시도 1회로 시작하고, 첫 다시 보내기는 간격의 첫 칸 뒤다
    public static SagaInstance startAccountDeletion(UUID sagaId, UserId userId, LocalDateTime requestedAt,
                                                    SagaRetryBackoff backoff) {
        return SagaInstance.builder()
                .sagaId(sagaId)
                .type(SagaType.ACCOUNT_DELETION)
                .targetId(userId.value().toString())
                .state(SagaState.PENDING)
                .attempts(1)
                .nextRetryAt(requestedAt.plus(backoff.delayAfter(1)))
                .build();
    }

    // 이 saga가 그 사용자의 탈퇴인가 — 정리 완료(14-6)의 saga ID와 사용자가 짝이 맞는지 본다
    public boolean isAccountDeletionOf(UserId userId) {
        return type == SagaType.ACCOUNT_DELETION && targetId.equals(userId.value().toString());
    }

    // 탈퇴 saga의 대상 사용자 — 다른 종류면 대상이 사용자가 아니다
    public UserId accountDeletionUserId() {
        if (type != SagaType.ACCOUNT_DELETION) {
            throw new InvalidSagaTargetException();
        }
        return new UserId(UUID.fromString(targetId));
    }

    // 다시 보낼 때가 됐는가 — 끝난 saga는 보내지 않는다
    public boolean isDueAt(LocalDateTime now) {
        return state.isPending() && !nextRetryAt.isAfter(now);
    }

    // 같은 saga ID로 요청을 한 번 더 썼다 — 시도를 하나 올리고 다음 시각을 간격만큼 미룬다
    public void retry(LocalDateTime now, SagaRetryBackoff backoff) {
        requirePending();
        this.attempts++;
        this.nextRetryAt = now.plus(backoff.delayAfter(attempts));
    }

    // 끝 — 더 보내지 않으니 다시 보낼 시각을 지운다. 끝난 saga를 다시 끝내는 것은 부르는 쪽 실수다
    public void complete() {
        requirePending();
        this.state = SagaState.COMPLETED;
        this.nextRetryAt = null;
    }

    // 끝내지 못했다 — 정리 대기로 두고 까닭만 남긴다. 다시 보낼 시각은 그대로라 다시 보내기가 이어서 보낸다(D-93)
    public void defer(String reason) {
        requirePending();
        this.lastError = reason;
    }

    private void requirePending() {
        if (!state.isPending()) {
            throw new InvalidSagaStateException();
        }
    }

    public Optional<LocalDateTime> getNextRetryAt() {
        return Optional.ofNullable(nextRetryAt);
    }

    public Optional<String> getLastError() {
        return Optional.ofNullable(lastError);
    }
}
