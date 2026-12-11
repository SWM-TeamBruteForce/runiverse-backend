package com.runiverse.running_service.unit_test.running.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_service.application.running.command.result.ApplyParticipantResultCommand;
import com.runiverse.running_service.application.running.command.result.ApplyParticipantResultHandler;
import com.runiverse.running_service.application.running.common.ParticipantEndReason;
import com.runiverse.running_service.application.running.common.ParticipantResult;
import com.runiverse.running_service.application.running.common.ParticipantResultApplier;
import com.runiverse.running_service.application.running.common.ResultRoomStatus;
import com.runiverse.running_service.application.running.exception.RunningResultNotApplicableException;
import com.runiverse.running_service.application.running.port.out.ReplicaEvent;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.application.running.common.ReplicaLagRecorder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("참가자 결과 반영 핸들러 단위 테스트")
class ApplyParticipantResultHandlerTest {

    private static final String TOPIC = "test.running-room.result";
    private static final String EVENT_ID = "01a1ee0f-4fee-7741-a7b1-7eeb86bb36b0";
    private static final Instant OCCURRED_AT = Instant.parse("2026-12-01T12:42:10Z");
    private static final String SUMMARY = "{\"running_room_id\":125}";

    @Mock
    private RecordInboxEventPort recordInboxEventPort;
    @Mock
    private ParticipantResultApplier participantResultApplier;
    @Mock
    private ReplicaLagRecorder replicaLagRecorder;

    @InjectMocks
    private ApplyParticipantResultHandler handler;

    private final ParticipantResult result = new ParticipantResult(new RunningRoomId(125L),
            new UserId(UuidCreator.getTimeOrderedEpoch()), 301L, ParticipantEndReason.NO_SHOW,
            RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null, ResultRoomStatus.IN_PROGRESS, null);

    @Test
    @DisplayName("처음 받은 결과면 방 번호를 대상으로 요약을 inbox에 남기고, 반영 지연을 걸어 둔 뒤 반영한다")
    void appliesFirstEvent() {
        // given
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, "125", SUMMARY)).willReturn(true);

        // when
        handler.handle(new ApplyParticipantResultCommand(TOPIC, EVENT_ID, result, SUMMARY, OCCURRED_AT));

        // then
        InOrder order = inOrder(recordInboxEventPort, replicaLagRecorder, participantResultApplier);
        order.verify(recordInboxEventPort).recordIfAbsent(TOPIC, EVENT_ID, "125", SUMMARY);
        order.verify(replicaLagRecorder).recordOnCompletion(ReplicaEvent.PARTICIPANT_RESULT, OCCURRED_AT);
        order.verify(participantResultApplier).apply(result);
    }

    @Test
    @DisplayName("이미 처리한 이벤트면 반영하지 않고 반영 지연도 남기지 않는다")
    void skipsDuplicateEvent() {
        // given
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, "125", SUMMARY)).willReturn(false);

        // when
        handler.handle(new ApplyParticipantResultCommand(TOPIC, EVENT_ID, result, SUMMARY, OCCURRED_AT));

        // then
        verifyNoInteractions(participantResultApplier, replicaLagRecorder);
    }

    @Test
    @DisplayName("반영할 수 없으면 예외를 그대로 올린다 — inbox 행과 함께 롤백되고 오류 처리기가 보관한다")
    void propagatesNotApplicable() {
        // given
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, "125", SUMMARY)).willReturn(true);
        willThrow(new RunningResultNotApplicableException("참가 행이 없다")).given(participantResultApplier).apply(result);

        // when & then
        assertThatThrownBy(() -> handler.handle(
                new ApplyParticipantResultCommand(TOPIC, EVENT_ID, result, SUMMARY, OCCURRED_AT)))
                .isInstanceOf(RunningResultNotApplicableException.class);
    }
}
