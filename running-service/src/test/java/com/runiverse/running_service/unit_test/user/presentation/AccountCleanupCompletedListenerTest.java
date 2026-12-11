package com.runiverse.running_service.unit_test.user.presentation;

import com.runiverse.running_service.application.running.common.ParticipantEndReason;
import com.runiverse.running_service.application.running.common.ParticipantResult;
import com.runiverse.running_service.application.running.common.ResultRoomStatus;
import com.runiverse.running_service.application.user.command.accountdeletion.CompleteAccountDeletionCommand;
import com.runiverse.running_service.application.user.port.in.CompleteAccountDeletionUsecase;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.presentation.running.kafka.InvalidRunningRoomResultMessageException;
import com.runiverse.running_service.presentation.running.kafka.RunningRoomResultMessageMapper;
import com.runiverse.running_service.presentation.user.kafka.AccountCleanupCompletedListener;
import com.runiverse.running_service.presentation.user.kafka.AccountCleanupCompletedMessageMapper;
import com.runiverse.running_service.presentation.user.kafka.InvalidAccountCleanupCompletedMessageException;
import com.runiverse.running_service.support.ContractFixtures;
import com.runiverse.running_service.support.ContractFixtures.Fixture;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 정리 완료 리스너 단위 테스트")
class AccountCleanupCompletedListenerTest {

    private static final Fixture SETTLED = ContractFixtures.load("account-cleanup.completed/settled");
    private static final Fixture NO_RESULT = ContractFixtures.load("account-cleanup.completed/no-result");

    private static final String ENV = "test.";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final UUID SAGA_ID = UUID.fromString("01a0f2d5-0000-7000-8000-000000000d01");
    private static final UUID USER_ID = UUID.fromString("01a0f2d4-6180-7000-8000-446655440000");

    @Mock
    private CompleteAccountDeletionUsecase completeAccountDeletionUsecase;

    private AccountCleanupCompletedListener listener;

    @BeforeEach
    void setUp() {
        listener = new AccountCleanupCompletedListener(
                new AccountCleanupCompletedMessageMapper(JSON, new RunningRoomResultMessageMapper(JSON)),
                completeAccountDeletionUsecase);
    }

    @Test
    @DisplayName("계약 픽스처의 정산 결과를 봉투의 사용자로 채워 Command로 옮긴다")
    void handlesSettledResult() {
        // when
        listener.onMessage(SETTLED.record(ENV));

        // then -> 결과는 14-3에서 user_id를 뺀 모양이다
        CompleteAccountDeletionCommand command = captured();
        assertThat(command.topic()).isEqualTo("test.account-cleanup.completed");
        assertThat(command.eventId()).isEqualTo(SETTLED.eventId());
        assertThat(command.sagaId()).isEqualTo(SAGA_ID);
        assertThat(command.userId()).isEqualTo(USER_ID);
        ParticipantResult result = command.result().orElseThrow();
        assertThat(result.runningRoomId()).isEqualTo(new RunningRoomId(125L));
        assertThat(result.userId()).isEqualTo(new UserId(USER_ID));
        assertThat(result.runningPlayerId()).isEqualTo(301L);
        assertThat(result.endReason()).isEqualTo(ParticipantEndReason.ACCOUNT_DELETION);
        assertThat(result.finalStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
        assertThat(result.findCooldownUntil()).isEmpty();
        assertThat(result.findRecord()).isEmpty();
        assertThat(result.roomStatus()).isEqualTo(ResultRoomStatus.IN_PROGRESS);
        assertThat(result.roomClosedAt()).isNull();
    }

    @Test
    @DisplayName("inbox 요약은 saga · 사용자 · 방 · 참가 번호다 — 결과 본문은 남기지 않는다")
    void summarizesSettledResult() throws Exception {
        // when
        listener.onMessage(SETTLED.record(ENV));

        // then
        assertThat(JSON.readTree(captured().summary())).isEqualTo(JSON.readTree("""
                {"saga_id":"01a0f2d5-0000-7000-8000-000000000d01",
                 "user_id":"01a0f2d4-6180-7000-8000-446655440000",
                 "running_room_id":125,"running_player_id":301}
                """));
    }

    @Test
    @DisplayName("계약 픽스처의 결과 없는 완료는 결과가 비어 있다")
    void handlesNoResult() {
        // when
        listener.onMessage(NO_RESULT.record(ENV));

        // then
        CompleteAccountDeletionCommand command = captured();
        assertThat(command.sagaId()).isEqualTo(SAGA_ID);
        assertThat(command.result()).isEmpty();
    }

    @Test
    @DisplayName("user_id가 Kafka key와 다르면 넘긴다")
    void rejectsKeyMismatch() {
        ConsumerRecord<String, String> record = NO_RESULT.record(ENV, UUID.randomUUID().toString(),
                NO_RESULT.valueJson(), NO_RESULT.eventId());

        assertThatThrownBy(() -> listener.onMessage(record))
                .isInstanceOf(InvalidAccountCleanupCompletedMessageException.class);
        verifyNoInteractions(completeAccountDeletionUsecase);
    }

    @Test
    @DisplayName("헤더 id가 없으면 넘긴다")
    void rejectsMissingEventId() {
        ConsumerRecord<String, String> record = NO_RESULT.record(ENV, NO_RESULT.key(), NO_RESULT.valueJson(), null);

        assertThatThrownBy(() -> listener.onMessage(record))
                .isInstanceOf(InvalidAccountCleanupCompletedMessageException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"schema_version", "event_type", "saga_id", "completed_at"})
    @DisplayName("필수 값이 빠지면 넘긴다")
    void rejectsMissingField(String field) {
        ObjectNode body = NO_RESULT.valueCopy();
        body.remove(field);

        assertThatThrownBy(() -> listener.onMessage(NO_RESULT.record(ENV, NO_RESULT.key(),
                ContractFixtures.json(body), NO_RESULT.eventId())))
                .isInstanceOf(InvalidAccountCleanupCompletedMessageException.class);
        verifyNoInteractions(completeAccountDeletionUsecase);
    }

    @Test
    @DisplayName("결과의 끝 사유가 탈퇴가 아니면 넘긴다 — 정리 완료의 정산은 언제나 탈퇴로 끝났다")
    void rejectsNonAccountDeletionReason() {
        ObjectNode body = SETTLED.valueCopy();
        ((ObjectNode) body.get("result")).put("end_reason", "LEFT_AFTER_CONFIRM");

        assertThatThrownBy(() -> listener.onMessage(SETTLED.record(ENV, SETTLED.key(),
                ContractFixtures.json(body), SETTLED.eventId())))
                .isInstanceOf(InvalidRunningRoomResultMessageException.class);
        verifyNoInteractions(completeAccountDeletionUsecase);
    }

    private CompleteAccountDeletionCommand captured() {
        ArgumentCaptor<CompleteAccountDeletionCommand> captor =
                ArgumentCaptor.forClass(CompleteAccountDeletionCommand.class);
        verify(completeAccountDeletionUsecase).handle(captor.capture());
        return captor.getValue();
    }
}
