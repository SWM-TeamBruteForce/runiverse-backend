package com.runiverse.running_service.unit_test.running.application;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_service.application.running.command.roomcombo.ApplyRoomCombosCommand;
import com.runiverse.running_service.application.running.command.roomcombo.ApplyRoomCombosHandler;
import com.runiverse.running_service.application.running.exception.RunningResultNotApplicableException;
import com.runiverse.running_service.application.running.port.out.ReplicaEvent;
import com.runiverse.running_service.application.running.port.out.RunningComboReplica;
import com.runiverse.running_service.application.running.port.out.SaveRunningComboReplicaPort;
import com.runiverse.running_service.domain.common.vo.UserId;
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
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("방 콤보 반영 핸들러 단위 테스트")
class ApplyRoomCombosHandlerTest {

    private static final String TOPIC = "test.running-room.result";
    private static final String EVENT_ID = "01a1ee0f-4fee-7741-a7b1-7eeb86bb36b2";
    private static final Instant OCCURRED_AT = Instant.parse("2026-12-01T12:42:10Z");
    private static final String SUMMARY = "{\"running_room_id\":125,\"combo_count\":1}";
    private static final RunningRoomId ROOM_ID = new RunningRoomId(125L);
    // Google 예제 — 점 3개
    private static final String THREE_POINTS = "_p~iF~ps|U_ulLnnqC_mqNvxq`@";
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 1, 21, 5);

    @Mock
    private RecordInboxEventPort recordInboxEventPort;
    @Mock
    private SaveRunningComboReplicaPort saveRunningComboReplicaPort;
    @Mock
    private ReplicaLagRecorder replicaLagRecorder;

    @InjectMocks
    private ApplyRoomCombosHandler handler;

    @Test
    @DisplayName("처음 받은 콤보면 inbox에 남긴 뒤 넣는다 — 경로 점 수가 콤보 횟수와 같다")
    void insertsFirstEvent() {
        // given
        List<RunningComboReplica> combos = List.of(combo(3, THREE_POINTS, THREE_POINTS));
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, "125", SUMMARY)).willReturn(true);

        // when
        handler.handle(new ApplyRoomCombosCommand(TOPIC, EVENT_ID, ROOM_ID, combos, SUMMARY, OCCURRED_AT));

        // then
        InOrder order = inOrder(recordInboxEventPort, replicaLagRecorder, saveRunningComboReplicaPort);
        order.verify(recordInboxEventPort).recordIfAbsent(TOPIC, EVENT_ID, "125", SUMMARY);
        order.verify(replicaLagRecorder).recordOnCompletion(ReplicaEvent.ROOM_COMBOS, OCCURRED_AT);
        order.verify(saveRunningComboReplicaPort).insertIfAbsent(ROOM_ID, combos);
    }

    @Test
    @DisplayName("경로가 없는 콤보는 점 수를 보지 않는다")
    void acceptsCombosWithoutRoute() {
        // given
        List<RunningComboReplica> combos = List.of(combo(5, null, null));
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, "125", SUMMARY)).willReturn(true);

        // when
        handler.handle(new ApplyRoomCombosCommand(TOPIC, EVENT_ID, ROOM_ID, combos, SUMMARY, OCCURRED_AT));

        // then
        verify(saveRunningComboReplicaPort).insertIfAbsent(ROOM_ID, combos);
    }

    @Test
    @DisplayName("이미 처리한 이벤트면 넣지 않고 반영 지연도 남기지 않는다")
    void skipsDuplicateEvent() {
        // given
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, "125", SUMMARY)).willReturn(false);

        // when
        handler.handle(new ApplyRoomCombosCommand(TOPIC, EVENT_ID, ROOM_ID,
                List.of(combo(3, THREE_POINTS, null)), SUMMARY, OCCURRED_AT));

        // then
        verifyNoInteractions(saveRunningComboReplicaPort, replicaLagRecorder);
    }

    @Test
    @DisplayName("한 콤보라도 경로 점 수가 콤보 횟수와 다르면 메시지 전체를 보관으로 보낸다 — 아무것도 남기지 않는다")
    void rejectsWholeMessageOnPointMismatch() {
        // given — 둘째 콤보의 뒤 사용자 경로가 점 3개인데 횟수는 4다
        List<RunningComboReplica> combos = List.of(combo(3, THREE_POINTS, THREE_POINTS),
                combo(4, null, THREE_POINTS));

        // when & then
        assertThatThrownBy(() -> handler.handle(new ApplyRoomCombosCommand(TOPIC, EVENT_ID, ROOM_ID, combos,
                SUMMARY, OCCURRED_AT)))
                .isInstanceOf(RunningResultNotApplicableException.class)
                .hasMessageContaining("comboCount=4")
                .hasMessageContaining("pointCount=3");
        verifyNoInteractions(recordInboxEventPort, saveRunningComboReplicaPort, replicaLagRecorder);
    }

    private static RunningComboReplica combo(int comboCount, String firstPolyline, String secondPolyline) {
        return new RunningComboReplica(new UserId(UuidCreator.getTimeOrderedEpoch()),
                new UserId(UuidCreator.getTimeOrderedEpoch()), 1, comboCount, firstPolyline, secondPolyline,
                START, START.plusMinutes(6));
    }
}
