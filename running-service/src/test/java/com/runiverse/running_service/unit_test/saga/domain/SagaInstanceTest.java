package com.runiverse.running_service.unit_test.saga.domain;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.saga.SagaInstance;
import com.runiverse.running_service.domain.saga.vo.SagaRetryBackoff;
import com.runiverse.running_service.domain.saga.exception.InvalidSagaAttemptsException;
import com.runiverse.running_service.domain.saga.exception.InvalidSagaStateException;
import com.runiverse.running_service.domain.saga.exception.InvalidSagaTargetException;
import com.runiverse.running_service.domain.saga.exception.SagaIdRequiredException;
import com.runiverse.running_service.domain.saga.vo.SagaState;
import com.runiverse.running_service.domain.saga.vo.SagaType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("saga 진행표 도메인 테스트")
class SagaInstanceTest {

    private static final SagaRetryBackoff BACKOFF = new SagaRetryBackoff(Duration.ofMinutes(1), Duration.ofMinutes(30));

    private static final UUID SAGA_ID = UuidCreator.getTimeOrderedEpoch();
    private static final UUID USER_ID = UuidCreator.getTimeOrderedEpoch();
    private static final LocalDateTime REQUESTED_AT = LocalDateTime.of(2026, 12, 9, 21, 30);

    @Test
    @DisplayName("탈퇴 접수는 사용자를 대상으로 정리 대기 · 시도 1회로 시작하고 첫 다시 보내기 시각을 건다")
    void startsAccountDeletion() {
        // when
        SagaInstance saga = SagaInstance.startAccountDeletion(
                SAGA_ID, new UserId(USER_ID), REQUESTED_AT, BACKOFF);

        // then
        assertThat(saga.getSagaId()).isEqualTo(SAGA_ID);
        assertThat(saga.getType()).isEqualTo(SagaType.ACCOUNT_DELETION);
        assertThat(saga.getTargetId()).isEqualTo(USER_ID.toString());
        assertThat(saga.getState()).isEqualTo(SagaState.PENDING);
        assertThat(saga.getAttempts()).isOne();
        assertThat(saga.getNextRetryAt()).contains(REQUESTED_AT.plusMinutes(1));
        assertThat(saga.getLastError()).isEmpty();
    }

    @Test
    @DisplayName("saga ID가 없으면 만들지 않는다")
    void rejectsMissingSagaId() {
        assertThatThrownBy(() -> base().sagaId(null).build()).isInstanceOf(SagaIdRequiredException.class);
    }

    @Test
    @DisplayName("종류나 대상이 없으면 만들지 않는다")
    void rejectsMissingTarget() {
        assertThatThrownBy(() -> base().type(null).build()).isInstanceOf(InvalidSagaTargetException.class);
        assertThatThrownBy(() -> base().targetId(" ").build()).isInstanceOf(InvalidSagaTargetException.class);
    }

    @Test
    @DisplayName("정리 대기인데 다시 보낼 시각이 없으면 만들지 않는다 — 다시 보내기가 그 saga를 찾지 못한다")
    void rejectsPendingWithoutRetryTime() {
        assertThatThrownBy(() -> base().nextRetryAt(null).build()).isInstanceOf(InvalidSagaStateException.class);
    }

    @Test
    @DisplayName("끝났는데 다시 보낼 시각이 있으면 만들지 않는다")
    void rejectsCompletedWithRetryTime() {
        assertThatThrownBy(() -> base().state(SagaState.COMPLETED).build())
                .isInstanceOf(InvalidSagaStateException.class);
    }

    @Test
    @DisplayName("끝난 saga는 다시 보낼 시각 없이 복원된다")
    void restoresCompleted() {
        SagaInstance saga = base().state(SagaState.COMPLETED).nextRetryAt(null).build();

        assertThat(saga.getState().isPending()).isFalse();
        assertThat(saga.getNextRetryAt()).isEmpty();
    }

    @Test
    @DisplayName("시도 횟수가 1보다 작으면 만들지 않는다 — 처음 쓴 요청이 1회다")
    void rejectsZeroAttempts() {
        assertThatThrownBy(() -> base().attempts(0).build()).isInstanceOf(InvalidSagaAttemptsException.class);
    }

    @Test
    @DisplayName("끝내면 다시 보낼 시각을 지운다")
    void completes() {
        SagaInstance saga = SagaInstance.startAccountDeletion(
                SAGA_ID, new UserId(USER_ID), REQUESTED_AT, BACKOFF);

        saga.complete();

        assertThat(saga.getState()).isEqualTo(SagaState.COMPLETED);
        assertThat(saga.getNextRetryAt()).isEmpty();
    }

    @Test
    @DisplayName("끝난 saga는 다시 끝내거나 미루지 못한다")
    void rejectsChangingCompleted() {
        SagaInstance saga = base().state(SagaState.COMPLETED).nextRetryAt(null).build();

        assertThatThrownBy(saga::complete).isInstanceOf(InvalidSagaStateException.class);
        assertThatThrownBy(() -> saga.defer("까닭")).isInstanceOf(InvalidSagaStateException.class);
    }

    @Test
    @DisplayName("미루면 정리 대기 그대로 까닭만 남고 다시 보낼 시각은 바뀌지 않는다")
    void defersKeepingRetryTime() {
        SagaInstance saga = base().build();

        saga.defer("넘긴 자리가 남아 있다");

        assertThat(saga.getState()).isEqualTo(SagaState.PENDING);
        assertThat(saga.getLastError()).contains("넘긴 자리가 남아 있다");
        assertThat(saga.getNextRetryAt()).contains(REQUESTED_AT.plusMinutes(1));
    }

    @Test
    @DisplayName("그 사용자의 탈퇴 saga인지 가린다")
    void matchesAccountDeletionTarget() {
        SagaInstance saga = base().build();

        assertThat(saga.isAccountDeletionOf(new UserId(USER_ID))).isTrue();
        assertThat(saga.isAccountDeletionOf(new UserId(UuidCreator.getTimeOrderedEpoch()))).isFalse();
    }

    @Test
    @DisplayName("다시 보내면 시도를 하나 올리고 다음 시각을 그 시도의 간격만큼 미룬다 — 두 번째 요청 뒤는 2분이다")
    void retriesWithBackoff() {
        SagaInstance saga = base().build();
        LocalDateTime now = REQUESTED_AT.plusMinutes(1);

        saga.retry(now, BACKOFF);

        assertThat(saga.getAttempts()).isEqualTo(2);
        assertThat(saga.getNextRetryAt()).contains(now.plusMinutes(2));
        assertThat(saga.getState()).isEqualTo(SagaState.PENDING);
    }

    @Test
    @DisplayName("끝난 saga는 다시 보내지 못한다")
    void rejectsRetryingCompleted() {
        SagaInstance saga = base().state(SagaState.COMPLETED).nextRetryAt(null).build();

        assertThatThrownBy(() -> saga.retry(REQUESTED_AT, BACKOFF)).isInstanceOf(InvalidSagaStateException.class);
    }

    @Test
    @DisplayName("다시 보낼 시각이 되면(같은 시각 포함) 보낼 때고, 끝난 saga는 보낼 때가 아니다")
    void isDueAtRetryTime() {
        SagaInstance saga = base().build();

        assertThat(saga.isDueAt(REQUESTED_AT.plusMinutes(1).minusNanos(1))).isFalse();
        assertThat(saga.isDueAt(REQUESTED_AT.plusMinutes(1))).isTrue();
        assertThat(base().state(SagaState.COMPLETED).nextRetryAt(null).build().isDueAt(REQUESTED_AT.plusDays(1)))
                .isFalse();
    }

    @Test
    @DisplayName("탈퇴 saga의 대상은 사용자다")
    void exposesAccountDeletionUser() {
        assertThat(base().build().accountDeletionUserId()).isEqualTo(new UserId(USER_ID));
    }

    private static SagaInstance.SagaInstanceBuilder base() {
        return SagaInstance.builder()
                .sagaId(SAGA_ID)
                .type(SagaType.ACCOUNT_DELETION)
                .targetId(USER_ID.toString())
                .state(SagaState.PENDING)
                .attempts(1)
                .nextRetryAt(REQUESTED_AT.plusMinutes(1));
    }
}
