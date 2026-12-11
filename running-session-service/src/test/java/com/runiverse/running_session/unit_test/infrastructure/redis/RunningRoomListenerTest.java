package com.runiverse.running_session.unit_test.infrastructure.redis;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.running.command.combo.BroadcastRunningComboCommand;
import com.runiverse.running_session.application.running.command.members.BroadcastRunningMembersCommand;
import com.runiverse.running_session.application.running.command.progress.BroadcastRunningProgressCommand;
import com.runiverse.running_session.application.running.command.ready.BroadcastRunningReadyCommand;
import com.runiverse.running_session.application.running.command.session.CloseAccountConnectionCommand;
import com.runiverse.running_session.application.running.command.session.CloseSupersededSessionCommand;
import com.runiverse.running_session.application.running.port.in.BroadcastRunningComboUsecase;
import com.runiverse.running_session.application.running.port.in.BroadcastRunningMembersUsecase;
import com.runiverse.running_session.application.running.port.in.BroadcastRunningProgressUsecase;
import com.runiverse.running_session.application.running.port.in.BroadcastRunningReadyUsecase;
import com.runiverse.running_session.application.running.port.in.CloseAccountConnectionUsecase;
import com.runiverse.running_session.application.running.port.in.CloseSupersededSessionUsecase;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.RunningComboRelation;
import com.runiverse.running_session.application.running.port.out.RunningComboUpdate;
import com.runiverse.running_session.application.running.port.out.RunningProgress;
import com.runiverse.running_session.infrastructure.redis.running.AccountCloseMessage;
import com.runiverse.running_session.infrastructure.redis.running.ComboMessage;
import com.runiverse.running_session.infrastructure.redis.running.MembersMessage;
import com.runiverse.running_session.infrastructure.redis.running.ProgressMessage;
import com.runiverse.running_session.infrastructure.redis.running.ReadyMessage;
import com.runiverse.running_session.infrastructure.redis.running.RunningRoomListener;
import com.runiverse.running_session.infrastructure.redis.running.RunningRoomMessage;
import com.runiverse.running_session.infrastructure.redis.running.RunningRoomMessageType;
import com.runiverse.running_session.infrastructure.redis.running.RunningRoomTask;
import com.runiverse.running_session.infrastructure.redis.running.RunningSupersedeMessage;
import com.runiverse.running_session.support.LogCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.DefaultMessage;
import org.springframework.data.redis.connection.Message;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

// 발행 어댑터가 만드는 것과 똑같은 봉투를 실제로 직렬화해 되먹인다
@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 방 채널 리스너 단위 테스트")
class RunningRoomListenerTest {

    private static final Long ROOM_ID = 42L;
    private static final UUID USER = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UUID SECOND = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f36");
    private static final UUID THIRD = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f37");
    private static final Instant REGISTERED_AT = Instant.parse("2026-12-08T10:00:00.123Z");
    private static final String CHANNEL = "running-session:room:" + ROOM_ID;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Mock
    private CloseSupersededSessionUsecase closeSupersededSessionUsecase;
    @Mock
    private BroadcastRunningProgressUsecase broadcastRunningProgressUsecase;
    @Mock
    private BroadcastRunningComboUsecase broadcastRunningComboUsecase;
    @Mock
    private BroadcastRunningReadyUsecase broadcastRunningReadyUsecase;
    @Mock
    private BroadcastRunningMembersUsecase broadcastRunningMembersUsecase;
    @Mock
    private CloseAccountConnectionUsecase closeAccountConnectionUsecase;

    // 두 줄을 따로 기록한다 — 넣은 일은 바로 돌려 왕복 검증이 그대로 통한다
    private final RecordingLane replaceable = new RecordingLane(true);
    private final RecordingLane control = new RecordingLane(true);
    private RunningRoomListener listener;

    @BeforeEach
    void setUp() {
        listener = listenerWith(replaceable, control);
    }

    private RunningRoomListener listenerWith(Executor replaceableLane, Executor controlLane) {
        return new RunningRoomListener(jsonMapper, closeSupersededSessionUsecase, broadcastRunningProgressUsecase,
                broadcastRunningComboUsecase, broadcastRunningReadyUsecase, broadcastRunningMembersUsecase,
                closeAccountConnectionUsecase, replaceableLane, controlLane);
    }

    @Test
    @DisplayName("진행 통지는 같은 봉투로 되살아난다")
    void progressRoundTrips() {
        // given -> 상태는 enum이라 이름으로 직렬화된다 — 가장 흔한 RUNNING이 아닌 값으로 왕복을 본다
        RunningProgress progress = new RunningProgress(USER, 0, 5_000, null, LiveRunningStatus.DISCONNECTED);

        // when
        listener.onMessage(published(RunningRoomMessageType.PROGRESS, ProgressMessage.of(ROOM_ID, progress)), null);

        // then
        ArgumentCaptor<BroadcastRunningProgressCommand> captor =
                ArgumentCaptor.forClass(BroadcastRunningProgressCommand.class);
        verify(broadcastRunningProgressUsecase).handle(captor.capture());
        assertThat(captor.getValue().runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(captor.getValue().progress()).isEqualTo(progress);
    }

    @Test
    @DisplayName("콤보 통은 방 채널을 건너도 수신자와 관계가 그대로 되살아나고 큰 줄에 선다")
    void comboMessageRoundTrips() {
        // given -> 관계 둘, 수신자 셋짜리 통
        RunningComboUpdate update = new RunningComboUpdate(
                Set.of(USER, SECOND, THIRD),
                List.of(
                        new RunningComboRelation(USER, SECOND, 18, 12, 30),
                        new RunningComboRelation(SECOND, THIRD, -7, 4, 4)));

        // when
        listener.onMessage(published(RunningRoomMessageType.COMBO, ComboMessage.of(ROOM_ID, update)), null);

        // then -> 다음 판정이 방 전체를 다시 나르므로 버려도 되는 줄이다
        ArgumentCaptor<BroadcastRunningComboCommand> captor =
                ArgumentCaptor.forClass(BroadcastRunningComboCommand.class);
        verify(broadcastRunningComboUsecase).handle(captor.capture());
        assertThat(captor.getValue().runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(captor.getValue().update()).isEqualTo(update);
        assertThat(replaceable.events()).containsExactly("combo");
        assertThat(control.events()).isEmpty();
    }

    @Test
    @DisplayName("겹치는 상대가 없는 통도 빈 관계 목록으로 되살아난다 — 목록이 비는 것이 곧 끊김 통지다")
    void emptyComboMessageRoundTrips() {
        // given
        RunningComboUpdate update = new RunningComboUpdate(Set.of(USER), List.of());

        // when
        listener.onMessage(published(RunningRoomMessageType.COMBO, ComboMessage.of(ROOM_ID, update)), null);

        // then
        ArgumentCaptor<BroadcastRunningComboCommand> captor =
                ArgumentCaptor.forClass(BroadcastRunningComboCommand.class);
        verify(broadcastRunningComboUsecase).handle(captor.capture());
        assertThat(captor.getValue().update().relations()).isEmpty();
        assertThat(captor.getValue().update().recipients()).containsExactly(USER);
    }

    @Test
    @DisplayName("다음 배치가 덮어쓰는 진행 · 끊김은 큰 줄에, 다시 오지 않는 FINISHED · SUPERSEDE는 작은 줄에 선다")
    void routesByWhetherNextBatchReplaces() {
        // when
        for (LiveRunningStatus status : List.of(LiveRunningStatus.RUNNING, LiveRunningStatus.PAUSED,
                LiveRunningStatus.DISCONNECTED)) {
            listener.onMessage(published(RunningRoomMessageType.PROGRESS,
                    ProgressMessage.of(ROOM_ID, new RunningProgress(USER, 0, 5_000, null, status))), null);
        }
        listener.onMessage(published(RunningRoomMessageType.PROGRESS, ProgressMessage.of(ROOM_ID,
                new RunningProgress(USER, 5_000, 5_000, 345, LiveRunningStatus.FINISHED))), null);
        listener.onMessage(published(new RunningSupersedeMessage(USER, "winner", REGISTERED_AT)), null);

        // then
        assertThat(replaceable.events()).containsExactly("progress", "progress", "progress");
        assertThat(control.events()).containsExactly("finished", "supersede");
    }

    @Test
    @DisplayName("큰 줄이 꽉 차 버리는 중에도 FINISHED와 SUPERSEDE는 처리된다")
    void deliversControlMessagesWhileReplaceableLaneDrops() {
        // given -> 큰 줄은 넣는 족족 버린다
        RunningRoomListener saturated = listenerWith(new RecordingLane(false), control);

        // when
        saturated.onMessage(published(RunningRoomMessageType.PROGRESS, ProgressMessage.of(ROOM_ID,
                new RunningProgress(USER, 1_200, 5_000, 345, LiveRunningStatus.RUNNING))), null);
        saturated.onMessage(published(RunningRoomMessageType.PROGRESS, ProgressMessage.of(ROOM_ID,
                new RunningProgress(USER, 5_000, 5_000, 345, LiveRunningStatus.FINISHED))), null);
        saturated.onMessage(published(new RunningSupersedeMessage(USER, "winner", REGISTERED_AT)), null);

        // then
        ArgumentCaptor<BroadcastRunningProgressCommand> progress =
                ArgumentCaptor.forClass(BroadcastRunningProgressCommand.class);
        verify(broadcastRunningProgressUsecase).handle(progress.capture());
        assertThat(progress.getValue().progress().status()).isEqualTo(LiveRunningStatus.FINISHED);
        verify(closeSupersededSessionUsecase)
                .handle(new CloseSupersededSessionCommand(USER, "winner", REGISTERED_AT));
    }

    @Test
    @DisplayName("갈아타기 통지는 이긴 연결 id와 등록 시각(밀리초까지)이 그대로 되살아나 작은 줄에서 처리된다")
    void supersedeRoundTripsOnControlLane() {
        // when
        listener.onMessage(published(new RunningSupersedeMessage(USER, "winner", REGISTERED_AT)), null);

        // then -> 등록 시각이 잘리면 같은 초에 다시 붙은 연결의 앞뒤를 잘못 가른다
        verify(closeSupersededSessionUsecase)
                .handle(new CloseSupersededSessionCommand(USER, "winner", REGISTERED_AT));
        assertThat(control.events()).containsExactly("supersede");
        assertThat(control.tasks).allSatisfy(task -> assertThat(task.roomId()).isEqualTo(ROOM_ID));
    }

    @Test
    @DisplayName("곧 시작 통지는 방 · 시작 시각이 그대로 되살아나 작은 줄에서 처리된다 — 한 번뿐이라 버리면 안 된다")
    void readyRoundTripsOnControlLane() {
        // given
        LocalDateTime startAt = LocalDateTime.of(2026, 12, 9, 19, 0);

        // when
        listener.onMessage(published(RunningRoomMessageType.READY, new ReadyMessage(ROOM_ID, startAt)), null);

        // then
        verify(broadcastRunningReadyUsecase).handle(new BroadcastRunningReadyCommand(ROOM_ID, startAt));
        assertThat(control.events()).containsExactly("ready");
        assertThat(replaceable.tasks).isEmpty();
    }

    @Test
    @DisplayName("대기 멤버 변화는 방 번호로 되살아나 제어 줄로 간다 — 버려도 되는 진행이 아니다")
    void membersRoundTripsOnControlLane() {
        // when
        listener.onMessage(published(RunningRoomMessageType.MEMBERS, new MembersMessage(ROOM_ID)), null);

        // then
        verify(broadcastRunningMembersUsecase).handle(new BroadcastRunningMembersCommand(ROOM_ID));
        assertThat(control.events()).containsExactly("members");
        assertThat(replaceable.tasks).isEmpty();
    }

    @Test
    @DisplayName("탈퇴 연결 닫기는 작은 줄로 되살아난다")
    void accountCloseRoundTripsOnControlLane() {
        // when
        listener.onMessage(published(RunningRoomMessageType.ACCOUNT_CLOSE, new AccountCloseMessage(USER)), null);

        // then
        verify(closeAccountConnectionUsecase).handle(new CloseAccountConnectionCommand(USER));
        assertThat(control.events()).containsExactly("account-close");
        assertThat(replaceable.tasks).isEmpty();
    }

    @Test
    @DisplayName("깨진 메시지 한 건은 삼키고 어느 줄에도 넣지 않는다")
    void swallowsBrokenMessage() {
        // when & then
        assertThatCode(() -> listener.onMessage(broken(), null)).doesNotThrowAnyException();
        assertThat(control.tasks).isEmpty();
        assertThat(replaceable.tasks).isEmpty();
        verifyNoInteractions(closeSupersededSessionUsecase, broadcastRunningProgressUsecase);
    }

    @Test
    @DisplayName("깨진 메시지는 보낸 쪽도 우리 서버라 채널과 원인 예외를 담아 ERROR로 남긴다")
    void logsBrokenMessageAsError() {
        LogCapture log = LogCapture.of(RunningRoomListener.class);
        try {
            // when
            listener.onMessage(broken(), null);

            // then
            assertThat(log.messages(Level.ERROR))
                    .containsExactly("[러닝] 방 채널 메시지 파싱 실패: 메시지 형식 불일치 - channel=" + CHANNEL);
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("모르는 종류의 메시지(다른 버전 서버)는 ERROR로 남기고 넘긴다")
    void logsUnknownTypeAsError() {
        LogCapture log = LogCapture.of(RunningRoomListener.class);
        Message unknown = new DefaultMessage(CHANNEL.getBytes(StandardCharsets.UTF_8),
                "{\"type\":\"NOPE\",\"data\":{}}".getBytes(StandardCharsets.UTF_8));
        try {
            // when & then
            assertThatCode(() -> listener.onMessage(unknown, null)).doesNotThrowAnyException();
            assertThat(log.messages(Level.ERROR)).hasSize(1);
            verifyNoInteractions(closeSupersededSessionUsecase);
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("처리 중 예외는 풀 스레드로 던지지 않고 방 · 종류와 함께 ERROR로 남긴다")
    void logsFailureInsideTask() {
        // given
        LogCapture log = LogCapture.of(RunningRoomTask.class);
        doThrow(new IllegalStateException("boom")).when(closeSupersededSessionUsecase)
                .handle(new CloseSupersededSessionCommand(USER, "winner", REGISTERED_AT));
        try {
            // when & then
            assertThatCode(() -> listener.onMessage(
                    published(new RunningSupersedeMessage(USER, "winner", REGISTERED_AT)), null))
                    .doesNotThrowAnyException();
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[러닝] 방 채널 메시지 처리 실패: 처리하지 못한 예외 - roomId=" + ROOM_ID + ", event=supersede");
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }

    // 발행 어댑터가 채널에 실어 보내는 것과 같은 형태의 메시지
    private Message published(RunningSupersedeMessage payload) {
        return published(RunningRoomMessageType.SUPERSEDE, payload);
    }

    private Message published(RunningRoomMessageType type, Object payload) {
        String body = jsonMapper.writeValueAsString(new RunningRoomMessage(type, payload));
        return new DefaultMessage(CHANNEL.getBytes(StandardCharsets.UTF_8), body.getBytes(StandardCharsets.UTF_8));
    }

    private static Message broken() {
        return new DefaultMessage(CHANNEL.getBytes(StandardCharsets.UTF_8),
                "{ 이건 JSON이 아니다".getBytes(StandardCharsets.UTF_8));
    }

    // 실행기 대신 넣은 일을 기록한다
    private static final class RecordingLane implements Executor {

        private final boolean runs;
        private final List<RunningRoomTask> tasks = new ArrayList<>();

        private RecordingLane(boolean runs) {
            this.runs = runs;
        }

        @Override
        public void execute(Runnable command) {
            RunningRoomTask task = (RunningRoomTask) command;
            tasks.add(task);
            if (runs) {
                task.run();
            }
        }

        private List<String> events() {
            return tasks.stream().map(RunningRoomTask::event).toList();
        }
    }
}
