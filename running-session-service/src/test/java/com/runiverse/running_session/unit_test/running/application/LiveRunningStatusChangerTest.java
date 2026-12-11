package com.runiverse.running_session.unit_test.running.application;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.running.command.status.ChangeLiveRunningStatusCommand;
import com.runiverse.running_session.application.running.command.status.ChangeLiveRunningStatusHandler;
import com.runiverse.running_session.application.running.common.LiveRunningStatusChanger;
import com.runiverse.running_session.application.running.port.out.ChangeLiveRunningStatusPort;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatusChange;
import com.runiverse.running_session.application.running.port.out.LoadRunningDistancePort;
import com.runiverse.running_session.application.running.port.out.MarkRunningComboPausedPort;
import com.runiverse.running_session.application.running.port.out.PublishRunningProgressPort;
import com.runiverse.running_session.application.running.port.out.RunningDistance;
import com.runiverse.running_session.application.running.port.out.RunningProgress;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.support.LogCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 화면 상태 변경기 · 상태 변경 핸들러 단위 테스트")
class LiveRunningStatusChangerTest {

    private static final long ROOM_ID = 125L;
    private static final UUID USER = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UserId USER_ID = new UserId(USER);

    @Mock
    private ChangeLiveRunningStatusPort changeLiveRunningStatusPort;
    @Mock
    private PublishRunningProgressPort publishRunningProgressPort;
    @Mock
    private LoadRunningDistancePort loadRunningDistancePort;
    @Mock
    private MarkRunningComboPausedPort markRunningComboPausedPort;

    private LiveRunningStatusChanger changer;

    @BeforeEach
    void setUp() {
        changer = new LiveRunningStatusChanger(changeLiveRunningStatusPort, publishRunningProgressPort,
                loadRunningDistancePort);
    }

    @Test
    @DisplayName("상태가 바뀌면 진행 모양으로 방에 알린다 — 거리는 반올림한 누적 거리, 페이스는 마지막 좌표의 값")
    void publishesWhenChanged() {
        // given
        given(changeLiveRunningStatusPort.change(ROOM_ID, USER_ID, LiveRunningStatus.DISCONNECTED))
                .willReturn(new LiveRunningStatusChange(LiveRunningStatus.RUNNING, LiveRunningStatus.DISCONNECTED));
        given(loadRunningDistancePort.loadDistance(ROOM_ID, USER_ID))
                .willReturn(new RunningDistance(1234.6, 41, 2, 37.5, 127.0, 330, null, null));

        // when
        changer.change(ROOM_ID, USER_ID, 5000, LiveRunningStatus.DISCONNECTED);

        // then
        verify(publishRunningProgressPort).publish(ROOM_ID,
                new RunningProgress(USER, 1235, 5000, 330, LiveRunningStatus.DISCONNECTED));
    }

    @Test
    @DisplayName("좌표가 들어오기 전이면 거리 0 · 페이스 null로 알린다")
    void publishesZeroBeforeLocations() {
        // given
        given(changeLiveRunningStatusPort.change(ROOM_ID, USER_ID, LiveRunningStatus.DISCONNECTED))
                .willReturn(new LiveRunningStatusChange(LiveRunningStatus.RUNNING, LiveRunningStatus.DISCONNECTED));
        given(loadRunningDistancePort.loadDistance(ROOM_ID, USER_ID)).willReturn(RunningDistance.empty());

        // when
        changer.change(ROOM_ID, USER_ID, 5000, LiveRunningStatus.DISCONNECTED);

        // then
        verify(publishRunningProgressPort).publish(ROOM_ID,
                new RunningProgress(USER, 0, 5000, null, LiveRunningStatus.DISCONNECTED));
    }

    @Test
    @DisplayName("그대로면 알리지 않는다 — 끝난 참가자의 늦은 끊김도 FINISHED가 막아 퍼지지 않는다")
    void doesNotPublishWhenUnchanged() {
        // given
        given(changeLiveRunningStatusPort.change(ROOM_ID, USER_ID, LiveRunningStatus.DISCONNECTED))
                .willReturn(new LiveRunningStatusChange(LiveRunningStatus.FINISHED, LiveRunningStatus.FINISHED));

        // when
        changer.change(ROOM_ID, USER_ID, 5000, LiveRunningStatus.DISCONNECTED);

        // then -> 거리도 읽지 않는다
        verifyNoInteractions(publishRunningProgressPort, loadRunningDistancePort);
    }

    @Test
    @DisplayName("거리를 읽지 못하면 알리지 않고 던지지 않으며 ERROR로 남긴다 — 상태는 이미 바뀌었다")
    void swallowsDistanceFailure() {
        // given
        LogCapture log = LogCapture.of(LiveRunningStatusChanger.class);
        given(changeLiveRunningStatusPort.change(ROOM_ID, USER_ID, LiveRunningStatus.DISCONNECTED))
                .willReturn(new LiveRunningStatusChange(LiveRunningStatus.RUNNING, LiveRunningStatus.DISCONNECTED));
        given(loadRunningDistancePort.loadDistance(ROOM_ID, USER_ID))
                .willThrow(new RedisConnectionFailureException("redis down"));
        try {
            // when & then
            assertThatCode(() -> changer.change(ROOM_ID, USER_ID, 5000, LiveRunningStatus.DISCONNECTED))
                    .doesNotThrowAnyException();
            verifyNoInteractions(publishRunningProgressPort);
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[러닝] 참가자 상태 변경 실패: 처리하지 못한 예외 - roomId=" + ROOM_ID + ", userId=" + USER
                            + ", status=DISCONNECTED");
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("Redis가 닿지 않아도 던지지 않고 방 · 사용자 · 상태와 원인을 ERROR로 남긴다")
    void swallowsFailure() {
        // given
        LogCapture log = LogCapture.of(LiveRunningStatusChanger.class);
        given(changeLiveRunningStatusPort.change(ROOM_ID, USER_ID, LiveRunningStatus.RUNNING))
                .willThrow(new RedisConnectionFailureException("redis down"));
        try {
            // when & then -> 표시용 값이라 시작 · 연결 정리를 막지 않는다
            assertThatCode(() -> changer.change(ROOM_ID, USER_ID, null, LiveRunningStatus.RUNNING))
                    .doesNotThrowAnyException();
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[러닝] 참가자 상태 변경 실패: 처리하지 못한 예외 - roomId=" + ROOM_ID + ", userId=" + USER
                            + ", status=RUNNING");
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("상태 변경 핸들러는 받은 방 · 목표 · 상태를 그대로 변경기에 넘긴다")
    void handlerDelegates() {
        // given
        given(changeLiveRunningStatusPort.change(ROOM_ID, USER_ID, LiveRunningStatus.RUNNING))
                .willReturn(new LiveRunningStatusChange(null, LiveRunningStatus.RUNNING));
        given(loadRunningDistancePort.loadDistance(ROOM_ID, USER_ID)).willReturn(RunningDistance.empty());
        ChangeLiveRunningStatusHandler handler = new ChangeLiveRunningStatusHandler(changer, markRunningComboPausedPort);

        // when
        handler.handle(new ChangeLiveRunningStatusCommand(USER, ROOM_ID, 5000, LiveRunningStatus.RUNNING));

        // then
        verify(publishRunningProgressPort).publish(ROOM_ID,
                new RunningProgress(USER, 0, 5000, null, LiveRunningStatus.RUNNING));
    }
}
