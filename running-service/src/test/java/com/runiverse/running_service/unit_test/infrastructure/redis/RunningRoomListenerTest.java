package com.runiverse.running_service.unit_test.infrastructure.redis;

import com.runiverse.running_service.application.running.command.combo.BroadcastRunningComboCommand;
import com.runiverse.running_service.application.running.command.progress.BroadcastRunningProgressCommand;
import com.runiverse.running_service.application.running.port.in.BroadcastRunningComboUsecase;
import com.runiverse.running_service.application.running.port.in.BroadcastRunningProgressUsecase;
import com.runiverse.running_service.application.running.command.session.CloseSupersededSessionCommand;
import com.runiverse.running_service.application.running.port.in.CloseSupersededSessionUsecase;
import com.runiverse.running_service.application.running.port.out.RunningComboRelation;
import com.runiverse.running_service.application.running.port.out.RunningComboUpdate;
import com.runiverse.running_service.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_service.application.running.port.out.RunningProgress;
import com.runiverse.running_service.infrastructure.redis.running.ComboMessage;
import com.runiverse.running_service.infrastructure.redis.running.ProgressMessage;
import com.runiverse.running_service.infrastructure.redis.running.RunningRoomListener;
import com.runiverse.running_service.infrastructure.redis.running.RunningRoomMessage;
import com.runiverse.running_service.infrastructure.redis.running.RunningRoomMessageType;
import com.runiverse.running_service.infrastructure.redis.running.RunningRoomTask;
import com.runiverse.running_service.infrastructure.redis.running.RunningSupersedeMessage;
import com.runiverse.running_service.support.LogCapture;
import ch.qos.logback.classic.Level;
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

// 발행 어댑터가 만드는 것과 똑같은 봉투를 실제로 직렬화해 되먹인다 —
// 콤보 통은 관계 목록을 중첩해 실어서, 평평한 진행 통지와 달리 복원이 깨질 여지가 있다
@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 방 채널 리스너 단위 테스트")
class RunningRoomListenerTest {

    private static final Long ROOM_ID = 42L;
    private static final UUID FIRST = UUID.randomUUID();
    private static final UUID SECOND = UUID.randomUUID();
    private static final UUID THIRD = UUID.randomUUID();

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Mock
    private CloseSupersededSessionUsecase closeSupersededSessionUsecase;

    @Mock
    private BroadcastRunningProgressUsecase broadcastRunningProgressUsecase;

    @Mock
    private BroadcastRunningComboUsecase broadcastRunningComboUsecase;

    // 두 줄을 따로 기록한다 — 넣은 일은 바로 돌려 기존 왕복 검증이 그대로 통한다
    private final RecordingLane replaceable = new RecordingLane(true);
    private final RecordingLane control = new RecordingLane(true);

    private RunningRoomListener listener;

    @BeforeEach
    void setUp() {
        listener = listenerWith(replaceable, control);
    }

    private RunningRoomListener listenerWith(Executor replaceableLane, Executor controlLane) {
        return new RunningRoomListener(
                jsonMapper,
                closeSupersededSessionUsecase,
                broadcastRunningProgressUsecase,
                broadcastRunningComboUsecase,
                replaceableLane,
                controlLane);
    }

    @Test
    @DisplayName("콤보 통은 방 채널을 건너도 수신자와 관계가 그대로 되살아난다")
    void comboMessageRoundTrips() {
        // given -> 관계 둘, 수신자 셋짜리 통
        RunningComboUpdate update = new RunningComboUpdate(
                Set.of(FIRST, SECOND, THIRD),
                List.of(
                        new RunningComboRelation(FIRST, SECOND, 18, 12, 30),
                        new RunningComboRelation(SECOND, THIRD, -7, 4, 4)));

        // when
        listener.onMessage(published(
                RunningRoomMessageType.COMBO, ComboMessage.of(ROOM_ID, update)), null);

        // then
        ArgumentCaptor<BroadcastRunningComboCommand> captor =
                ArgumentCaptor.forClass(BroadcastRunningComboCommand.class);
        verify(broadcastRunningComboUsecase).handle(captor.capture());
        assertThat(captor.getValue().runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(captor.getValue().update()).isEqualTo(update);
    }

    @Test
    @DisplayName("겹치는 상대가 없는 통도 빈 관계 목록으로 되살아난다")
    void emptyComboMessageRoundTrips() {
        // given -> 목록이 비는 것이 곧 끊김 통지라 중간에 사라지면 안 된다
        RunningComboUpdate update = new RunningComboUpdate(Set.of(FIRST), List.of());

        // when
        listener.onMessage(published(
                RunningRoomMessageType.COMBO, ComboMessage.of(ROOM_ID, update)), null);

        // then
        ArgumentCaptor<BroadcastRunningComboCommand> captor =
                ArgumentCaptor.forClass(BroadcastRunningComboCommand.class);
        verify(broadcastRunningComboUsecase).handle(captor.capture());
        assertThat(captor.getValue().update().relations()).isEmpty();
        assertThat(captor.getValue().update().recipients()).containsExactly(FIRST);
    }

    @Test
    @DisplayName("진행 통지도 같은 봉투로 되살아난다")
    void progressMessageRoundTrips() {
        // given -> 상태는 enum이라 이름으로 직렬화된다 — 가장 흔한 RUNNING이 아닌 값으로 왕복을 확인한다
        RunningProgress progress = new RunningProgress(FIRST, 3_433, 5_000, 345, LiveRunningStatus.PAUSED);

        // when
        listener.onMessage(published(
                RunningRoomMessageType.PROGRESS, ProgressMessage.of(ROOM_ID, progress)), null);

        // then
        ArgumentCaptor<BroadcastRunningProgressCommand> captor =
                ArgumentCaptor.forClass(BroadcastRunningProgressCommand.class);
        verify(broadcastRunningProgressUsecase).handle(captor.capture());
        assertThat(captor.getValue().progress()).isEqualTo(progress);
    }

    @Test
    @DisplayName("깨진 메시지 한 건은 삼키고 이후 수신을 막지 않는다")
    void swallowsBrokenMessage() {
        // given
        Message broken = new DefaultMessage(
                new byte[0], "{ 이건 JSON이 아니다".getBytes(StandardCharsets.UTF_8));

        // when & then
        assertThatCode(() -> listener.onMessage(broken, null)).doesNotThrowAnyException();
        verifyNoInteractions(broadcastRunningComboUsecase, broadcastRunningProgressUsecase);
    }

    @Test
    @DisplayName("깨진 메시지는 보낸 쪽도 우리 서버라 채널과 원인 예외를 담아 ERROR로 남긴다")
    void logsBrokenMessageAsError() {
        // given
        LogCapture log = LogCapture.of(RunningRoomListener.class);
        Message broken = new DefaultMessage(
                ("running:room:" + ROOM_ID).getBytes(StandardCharsets.UTF_8),
                "{ 이건 JSON이 아니다".getBytes(StandardCharsets.UTF_8));

        try {
            // when
            listener.onMessage(broken, null);

            // then -> 배포 중 버전이 섞였거나 직렬화 버그다
            assertThat(log.messages(Level.ERROR))
                    .containsExactly("[러닝] 방 채널 메시지 파싱 실패: 메시지 형식 불일치 - channel=running:room:" + ROOM_ID);
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("다음 배치가 덮어쓰는 진행·콤보는 큰 줄에, 다시 오지 않는 FINISHED·SUPERSEDE는 작은 줄에 선다")
    void routesByWhetherNextBatchReplaces() {
        // when
        for (LiveRunningStatus status : List.of(LiveRunningStatus.RUNNING, LiveRunningStatus.PAUSED,
                LiveRunningStatus.DISCONNECTED)) {
            listener.onMessage(published(RunningRoomMessageType.PROGRESS,
                    ProgressMessage.of(ROOM_ID, new RunningProgress(FIRST, 100, 5_000, 345, status))), null);
        }
        listener.onMessage(published(RunningRoomMessageType.COMBO,
                ComboMessage.of(ROOM_ID, new RunningComboUpdate(Set.of(FIRST), List.of()))), null);
        listener.onMessage(published(RunningRoomMessageType.PROGRESS, ProgressMessage.of(ROOM_ID,
                new RunningProgress(FIRST, 5_000, 5_000, 345, LiveRunningStatus.FINISHED))), null);
        listener.onMessage(published(RunningRoomMessageType.SUPERSEDE,
                new RunningSupersedeMessage(FIRST, "winner")), null);

        // then -> 일시정지·끊김은 재개·다시 붙기 뒤 첫 배치가 덮어쓴다. 끝난 사람은 배치가 없고, 옛 소켓 닫기는 한 번뿐이다
        assertThat(replaceable.events()).containsExactly("progress", "progress", "progress", "combo");
        assertThat(control.events()).containsExactly("finished", "supersede");
        // 버리는 쪽이 어느 방의 무엇인지 남길 수 있게 채널의 방 번호를 싣는다
        assertThat(control.tasks).allSatisfy(task -> assertThat(task.roomId()).isEqualTo(ROOM_ID));
    }

    @Test
    @DisplayName("큰 줄이 꽉 차 버리는 중에도 FINISHED와 SUPERSEDE는 처리된다")
    void deliversControlMessagesWhileReplaceableLaneDrops() {
        // given -> 큰 줄은 넣는 족족 버린다(대기 줄 가득 참)
        RunningRoomListener saturated = listenerWith(new RecordingLane(false), control);

        // when
        saturated.onMessage(published(RunningRoomMessageType.PROGRESS, ProgressMessage.of(ROOM_ID,
                new RunningProgress(FIRST, 1_200, 5_000, 345, LiveRunningStatus.RUNNING))), null);
        saturated.onMessage(published(RunningRoomMessageType.PROGRESS, ProgressMessage.of(ROOM_ID,
                new RunningProgress(SECOND, 5_000, 5_000, 345, LiveRunningStatus.FINISHED))), null);
        saturated.onMessage(published(RunningRoomMessageType.SUPERSEDE,
                new RunningSupersedeMessage(THIRD, "winner")), null);

        // then -> 같은 줄이면 상대 화면에 영원히 '뛰는 중'으로 남고, 옛 서버가 idle timeout 뒤 가짜 끊김을 퍼뜨린다
        ArgumentCaptor<BroadcastRunningProgressCommand> progress =
                ArgumentCaptor.forClass(BroadcastRunningProgressCommand.class);
        verify(broadcastRunningProgressUsecase).handle(progress.capture());
        assertThat(progress.getValue().progress().status()).isEqualTo(LiveRunningStatus.FINISHED);
        verify(closeSupersededSessionUsecase).handle(new CloseSupersededSessionCommand(THIRD, "winner"));
    }

    @Test
    @DisplayName("처리 중 예외는 풀 스레드로 던지지 않고 방·종류와 함께 ERROR로 남긴다")
    void logsFailureInsideTask() {
        // given -> 지금까지는 컨테이너가 잡아 주던 몫이다. 풀 스레드로 던지면 스레드가 죽고 로그 형식이 흐트러진다
        LogCapture log = LogCapture.of(RunningRoomTask.class);
        doThrow(new IllegalStateException("boom")).when(closeSupersededSessionUsecase).handle(
                new CloseSupersededSessionCommand(FIRST, "winner"));

        try {
            // when & then
            assertThatCode(() -> listener.onMessage(published(RunningRoomMessageType.SUPERSEDE,
                    new RunningSupersedeMessage(FIRST, "winner")), null)).doesNotThrowAnyException();
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[러닝] 방 채널 메시지 처리 실패: 처리하지 못한 예외 - roomId=" + ROOM_ID + ", event=supersede");
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("깨진 메시지는 어느 줄에도 넣지 않는다")
    void doesNotQueueBrokenMessage() {
        // when
        listener.onMessage(new DefaultMessage(channel(), "{ 이건 JSON이 아니다".getBytes(StandardCharsets.UTF_8)), null);

        // then
        assertThat(replaceable.tasks).isEmpty();
        assertThat(control.tasks).isEmpty();
    }

    // 발행 어댑터가 채널에 실어 보내는 것과 같은 형태의 메시지
    private Message published(RunningRoomMessageType type, Object payload) {
        String body = jsonMapper.writeValueAsString(new RunningRoomMessage(type, payload));
        return new DefaultMessage(channel(), body.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] channel() {
        return ("running:room:" + ROOM_ID).getBytes(StandardCharsets.UTF_8);
    }

    // 실행기 대신 넣은 일을 기록한다 — runs=false면 넣는 족족 버리는 꽉 찬 줄이다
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
