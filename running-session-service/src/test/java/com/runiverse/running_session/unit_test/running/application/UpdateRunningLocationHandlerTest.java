package com.runiverse.running_session.unit_test.running.application;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.running.command.combo.RunningComboSignal;
import com.runiverse.running_session.application.running.command.combo.UpdateRunningComboJudge;
import com.runiverse.running_session.application.running.command.location.UpdateRunningFinishJudge;
import com.runiverse.running_session.application.running.command.location.UpdateRunningLocationCommand;
import com.runiverse.running_session.application.running.command.location.UpdateRunningLocationHandler;
import com.runiverse.running_session.application.running.command.location.UpdateRunningLocationResult;
import com.runiverse.running_session.application.running.common.TrackDistance;
import com.runiverse.running_session.application.running.exception.PauseSegmentDecreasedException;
import com.runiverse.running_session.application.running.exception.RunningTrackUnavailableException;
import com.runiverse.running_session.application.running.port.out.AppendRunningTrackPort;
import com.runiverse.running_session.application.running.port.out.ChangeLiveRunningStatusPort;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatusChange;
import com.runiverse.running_session.application.running.port.out.LoadLiveRunningStatusPort;
import com.runiverse.running_session.application.running.port.out.LoadRunningDistancePort;
import com.runiverse.running_session.application.running.port.out.PublishRunningProgressPort;
import com.runiverse.running_session.application.running.port.out.RunningDistance;
import com.runiverse.running_session.application.running.port.out.RunningProgress;
import com.runiverse.running_session.application.running.port.out.SaveRunningDistancePort;
import com.runiverse.running_session.application.running.port.out.TrackPoint;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.support.LogCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static com.runiverse.running_session.support.TrackFilterFixtures.DEFAULT_PROPERTIES;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 위치 업데이트 단위 테스트")
public class UpdateRunningLocationHandlerTest {

    private static final UUID USER_ID = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final long ROOM_ID = 125L;
    private static final int TARGET_DISTANCE_METERS = 5_000;
    private static final double BASE_LATITUDE = 37.5665;
    private static final double BASE_LONGITUDE = 126.9780;
    // 좌표 하나당 위도 증분 — 대략 11m 간격이라 사람이 뛰는 속도와 비슷하다
    private static final double LATITUDE_STEP = 0.0001;
    // 직전 배치가 남겨 둔 페이스 — trackPoint의 기본값(357)과 달라야 덮였는지 구분된다
    private static final int STORED_PACE = 400;

    @Mock
    private AppendRunningTrackPort appendRunningTrackPort;

    @Mock
    private LoadRunningDistancePort loadRunningDistancePort;

    @Mock
    private SaveRunningDistancePort saveRunningDistancePort;

    @Mock
    private PublishRunningProgressPort publishRunningProgressPort;

    // 기본은 목의 기본값 그대로다 — append가 0을 돌려줘 상태를 읽기만 하고, 읽은 값이 비어 RUNNING으로 본다
    @Mock
    private ChangeLiveRunningStatusPort changeLiveRunningStatusPort;

    @Mock
    private LoadLiveRunningStatusPort loadLiveRunningStatusPort;

    @Mock
    private UpdateRunningComboJudge updateRunningComboJudge;

    // 목표 도달 판정과 종료 확정은 판정기의 몫이다 — 여기서는 무엇을 넘기고 결과를 어떻게 돌려주는지만 본다
    @Mock
    private UpdateRunningFinishJudge updateRunningFinishJudge;

    private UpdateRunningLocationHandler updateRunningLocationHandler;

    @BeforeEach
    void setUp() {
        // 트랙 필터 설정은 값 객체라 목으로 둘 수 없다 — @InjectMocks 대신 직접 조립한다
        updateRunningLocationHandler = new UpdateRunningLocationHandler(
                appendRunningTrackPort,
                loadRunningDistancePort,
                saveRunningDistancePort,
                changeLiveRunningStatusPort,
                loadLiveRunningStatusPort,
                publishRunningProgressPort,
                updateRunningComboJudge,
                updateRunningFinishJudge,
                DEFAULT_PROPERTIES);
        // 좌표를 한 번도 못 받은 상태가 기본이다 — 첫 배치도 같은 경로로 흐른다.
        // 적재 실패 테스트는 여기까지 오지도 않으므로 lenient로 둔다
        lenient().when(loadRunningDistancePort.loadDistance(anyLong(), any()))
                .thenReturn(RunningDistance.empty());
        // 판정기 mock의 기본값은 null이다 — 목표와 무관한 테스트는 "아직 뛰는 중"으로 둔다
        lenient().when(updateRunningFinishJudge.judge(anyLong(), any(), any(), anyDouble()))
                .thenReturn(UpdateRunningLocationResult.ofRunning());
    }

    private static TrackPoint trackPoint(long sequence) {
        return trackPoint(sequence, 357);
    }

    // 순번이 커질수록 북쪽으로 일정하게 나아간다 — 누적 거리를 예측할 수 있게 한다
    private static TrackPoint trackPoint(long sequence, Integer paceSecondsPerKm) {
        return trackPoint(sequence, paceSecondsPerKm, 0);
    }

    private static TrackPoint pausedPoint(long sequence, int pauseSegment) {
        return trackPoint(sequence, 357, pauseSegment);
    }

    private static TrackPoint trackPoint(long sequence, Integer paceSecondsPerKm, int pauseSegment) {
        return new TrackPoint(
                sequence,
                BASE_LATITUDE + sequence * LATITUDE_STEP,
                BASE_LONGITUDE,
                38.5,
                4.2,
                2.8,
                181.0,
                174,
                paceSecondsPerKm,
                LocalDateTime.of(2026, 8, 25, 7, 30, (int) sequence), pauseSegment);
    }

    private UpdateRunningLocationCommand command(List<TrackPoint> points) {
        return new UpdateRunningLocationCommand(
                USER_ID, ROOM_ID, TARGET_DISTANCE_METERS, points);
    }

    private RunningDistance captureSaved() {
        ArgumentCaptor<RunningDistance> captor = ArgumentCaptor.forClass(RunningDistance.class);
        verify(saveRunningDistancePort).saveDistance(eq(ROOM_ID), eq(new UserId(USER_ID)),
                captor.capture());
        return captor.getValue();
    }

    private RunningProgress capturePublished() {
        ArgumentCaptor<RunningProgress> captor = ArgumentCaptor.forClass(RunningProgress.class);
        verify(publishRunningProgressPort).publish(eq(ROOM_ID), captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("받은 좌표를 순서 그대로 트랙에 넘긴다")
    void appendsPointsInOrder() {
        // given
        List<TrackPoint> points = List.of(trackPoint(1L), trackPoint(2L), trackPoint(3L));

        // when
        updateRunningLocationHandler.handle(command(points));

        // then
        verify(appendRunningTrackPort).append(ROOM_ID, new UserId(USER_ID), points);
    }

    @Test
    @DisplayName("좌표가 비어 있어도 트랙 적재를 호출한다")
    void appendsEvenWhenPointsAreEmpty() {
        // given -> 빈 배치를 걸러내는 책임은 핸들러가 아니라 요청 검증에 있다
        // when
        updateRunningLocationHandler.handle(command(List.of()));

        // then
        verify(appendRunningTrackPort).append(eq(ROOM_ID), eq(new UserId(USER_ID)), anyList());
    }

    @Test
    @DisplayName("첫 배치는 배치 안 구간만 누적하고 마지막 좌표를 남긴다")
    void accumulatesWithinFirstBatch() {
        // given -> 직전 좌표가 없으므로 첫 좌표는 거리에 기여하지 않는다
        List<TrackPoint> points = List.of(trackPoint(0L), trackPoint(1L), trackPoint(2L));

        // when
        updateRunningLocationHandler.handle(command(points));

        // then
        double expected = TrackDistance.between(points.get(0), points.get(1))
                + TrackDistance.between(points.get(1), points.get(2));
        RunningDistance saved = captureSaved();
        assertThat(saved.meters()).isEqualTo(expected, org.assertj.core.data.Offset.offset(0.01));
        // 다음 배치가 이 좌표에서 이어붙이므로 마지막 값이 남아야 한다
        assertThat(saved.lastSequence()).isEqualTo(2L);
        assertThat(saved.lastLatitude()).isEqualTo(points.get(2).latitude());
        assertThat(saved.lastLongitude()).isEqualTo(points.get(2).longitude());
    }

    @Test
    @DisplayName("배치와 배치 사이 구간도 이어서 누적한다")
    void accumulatesAcrossBatches() {
        // given -> 직전 배치의 마지막 좌표가 순번 2였다
        TrackPoint previous = trackPoint(2L);
        given(loadRunningDistancePort.loadDistance(anyLong(), any())).willReturn(
                new RunningDistance(100.0, 2L, 0, previous.latitude(), previous.longitude(),
                        previous.currentPaceSecondsPerKm(), null, null));
        List<TrackPoint> points = List.of(trackPoint(3L), trackPoint(4L));

        // when
        updateRunningLocationHandler.handle(command(points));

        // then -> 이 구간이 빠지면 10초마다 한 칸씩 거리가 새어나간다
        double expected = 100.0
                + TrackDistance.between(previous, points.get(0))
                + TrackDistance.between(points.get(0), points.get(1));
        assertThat(captureSaved().meters())
                .isEqualTo(expected, org.assertj.core.data.Offset.offset(0.01));
    }

    @Test
    @DisplayName("이미 반영한 순번은 다시 더하지 않는다")
    void skipsAlreadyAccumulatedSequences() {
        // given -> 재연결하면 클라는 로컬 트랙 전체를 순번 0부터 다시 보낸다.
        // 그대로 더하면 거리가 두 배가 된다
        TrackPoint previous = trackPoint(2L);
        RunningDistance stored = new RunningDistance(
                100.0, 2L, 0, previous.latitude(), previous.longitude(), STORED_PACE, null, null);
        given(loadRunningDistancePort.loadDistance(anyLong(), any())).willReturn(stored);

        // when -> 0,1,2는 이미 반영된 순번이다
        updateRunningLocationHandler.handle(
                command(List.of(trackPoint(0L), trackPoint(1L), trackPoint(2L))));

        // then
        RunningDistance saved = captureSaved();
        assertThat(saved.meters()).isEqualTo(100.0);
        assertThat(saved.lastSequence()).isEqualTo(2L);
    }

    @Test
    @DisplayName("진행 정보를 방 채널로 발행한다")
    void publishesProgress() {
        // given
        List<TrackPoint> points = List.of(trackPoint(0L), trackPoint(1L));

        // when
        updateRunningLocationHandler.handle(command(points));

        // then
        RunningProgress published = capturePublished();
        assertThat(published.userId()).isEqualTo(USER_ID);
        assertThat(published.targetDistanceMeters()).isEqualTo(TARGET_DISTANCE_METERS);
        assertThat(published.distanceMeters()).isEqualTo(captureSaved().metersRounded());
        assertThat(published.status()).isEqualTo(LiveRunningStatus.RUNNING);
    }

    @Test
    @DisplayName("처음 보는 좌표가 오면 멈춤을 풀고 RUNNING을 싣는다")
    void freshPointsReleasePause() {
        // given -> RESUME이 유실돼도 다시 뛰기 시작한 좌표가 멈춤을 푼다
        given(appendRunningTrackPort.append(anyLong(), any(), anyList())).willReturn(2);
        given(changeLiveRunningStatusPort.change(ROOM_ID, new UserId(USER_ID), LiveRunningStatus.RUNNING))
                .willReturn(LiveRunningStatusChange.of(LiveRunningStatus.PAUSED, LiveRunningStatus.RUNNING));

        // when
        updateRunningLocationHandler.handle(command(List.of(trackPoint(0L), trackPoint(1L))));

        // then -> 상태 변화는 따로 알리지 않고 이 진행 통지가 싣고 나간다
        assertThat(capturePublished().status()).isEqualTo(LiveRunningStatus.RUNNING);
    }

    @Test
    @DisplayName("끊김으로 남아 있어도 처음 보는 좌표가 오면 RUNNING을 싣는다")
    void freshPointsReleaseDisconnected() {
        // given -> 재연결 뒤 옛 연결의 끊김이 늦게 반영된 경우다
        given(appendRunningTrackPort.append(anyLong(), any(), anyList())).willReturn(1);
        given(changeLiveRunningStatusPort.change(ROOM_ID, new UserId(USER_ID), LiveRunningStatus.RUNNING))
                .willReturn(LiveRunningStatusChange.of(LiveRunningStatus.DISCONNECTED, LiveRunningStatus.RUNNING));

        // when
        updateRunningLocationHandler.handle(command(List.of(trackPoint(0L))));

        // then
        assertThat(capturePublished().status()).isEqualTo(LiveRunningStatus.RUNNING);
    }

    @Test
    @DisplayName("재전송분만 온 배치는 상태를 바꾸지 않고 읽은 그대로 싣는다")
    void retransmissionKeepsStatus() {
        // given -> 재연결하면 로컬 트랙을 처음부터 다시 보낸다. 멈춘 채 재연결한 사람이 풀리면 안 된다
        given(appendRunningTrackPort.append(anyLong(), any(), anyList())).willReturn(0);
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_ID)))
                .willReturn(Optional.of(LiveRunningStatus.PAUSED));

        // when
        updateRunningLocationHandler.handle(command(List.of(trackPoint(0L))));

        // then
        assertThat(capturePublished().status()).isEqualTo(LiveRunningStatus.PAUSED);
        verify(changeLiveRunningStatusPort, never()).change(anyLong(), any(), any());
    }

    @Test
    @DisplayName("재전송분만 왔는데 상태가 없으면 RUNNING으로 본다")
    void retransmissionWithoutStatusIsRunning() {
        // given -> 좌표를 보내고 있다는 것 자체가 근거다
        given(appendRunningTrackPort.append(anyLong(), any(), anyList())).willReturn(0);
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_ID))).willReturn(Optional.empty());

        // when
        updateRunningLocationHandler.handle(command(List.of(trackPoint(0L))));

        // then
        assertThat(capturePublished().status()).isEqualTo(LiveRunningStatus.RUNNING);
    }

    @Test
    @DisplayName("끝난 참가자의 늦은 배치는 저장·누적·통지·콤보·종료 판정을 모두 건너뛰고 끝났다고 답한다")
    void skipsLateBatchAfterFinish() {
        // given -> 종료 때 비운 버퍼가 다시 쌓이고 끝난 사람의 거리가 늘어나면 안 된다
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_ID)))
                .willReturn(Optional.of(LiveRunningStatus.FINISHED));

        // when
        UpdateRunningLocationResult result =
                updateRunningLocationHandler.handle(command(List.of(trackPoint(0L), trackPoint(1L))));

        // then -> 끝났다고 답해야 WS가 RUNNING_FINISHED를 다시 보내 클라가 로컬 트랙을 지운다
        assertThat(result.finished()).isTrue();
        verify(appendRunningTrackPort, never()).append(anyLong(), any(), anyList());
        verify(saveRunningDistancePort, never()).saveDistance(anyLong(), any(), any());
        verify(publishRunningProgressPort, never()).publish(anyLong(), any());
        verify(updateRunningComboJudge, never()).judge(anyLong(), any(), any());
        verify(changeLiveRunningStatusPort, never()).change(anyLong(), any(), any());
    }

    @Test
    @DisplayName("끝나지 않은 참가자는 상태가 무엇이든 배치를 받는다")
    void acceptsBatchUnlessFinished() {
        // given -> 멈춤·끊김은 막지 않는다. 처음 보는 좌표가 그 상태를 푼다
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_ID)))
                .willReturn(Optional.of(LiveRunningStatus.DISCONNECTED));
        given(appendRunningTrackPort.append(anyLong(), any(), anyList())).willReturn(1);
        given(changeLiveRunningStatusPort.change(ROOM_ID, new UserId(USER_ID), LiveRunningStatus.RUNNING))
                .willReturn(LiveRunningStatusChange.of(LiveRunningStatus.DISCONNECTED, LiveRunningStatus.RUNNING));

        // when
        UpdateRunningLocationResult result =
                updateRunningLocationHandler.handle(command(List.of(trackPoint(0L))));

        // then
        assertThat(result.finished()).isFalse();
        verify(appendRunningTrackPort).append(anyLong(), any(), anyList());
        assertThat(capturePublished().status()).isEqualTo(LiveRunningStatus.RUNNING);
    }

    @Test
    @DisplayName("상태를 못 읽으면 끝나지 않은 것으로 보고 배치를 받는다")
    void acceptsBatchWhenStatusUnreadable() {
        // given -> 끝난 사람을 놓치면 버퍼가 TTL까지 남을 뿐이지만, 뛰는 사람을 막으면 좌표가 사라진다
        LogCapture log = LogCapture.of(UpdateRunningLocationHandler.class);
        given(loadLiveRunningStatusPort.load(anyLong(), any()))
                .willThrow(new RuntimeException("redis down"));

        try {
            // when
            updateRunningLocationHandler.handle(command(List.of(trackPoint(0L))));

            // then -> 좌표는 저장되고 진행도 알린다. 삼키는 곳이라 원인 예외를 담아 ERROR로 남긴다
            verify(appendRunningTrackPort).append(anyLong(), any(), anyList());
            verify(publishRunningProgressPort).publish(anyLong(), any());
            assertThat(log.messages(Level.ERROR)).contains(
                    "[러닝] 참가자 상태 조회 실패: 처리하지 못한 예외 - roomId=" + ROOM_ID + ", userId=" + USER_ID);
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("상태 갱신에 실패해도 RUNNING으로 진행을 알린다")
    void statusFailureDoesNotStopProgress() {
        // given -> 표시용 값이라 러닝을 막을 이유가 없다
        LogCapture log = LogCapture.of(UpdateRunningLocationHandler.class);
        given(appendRunningTrackPort.append(anyLong(), any(), anyList())).willReturn(1);
        given(changeLiveRunningStatusPort.change(anyLong(), any(), any()))
                .willThrow(new RuntimeException("redis down"));

        try {
            // when
            updateRunningLocationHandler.handle(command(List.of(trackPoint(0L))));

            // then -> 삼키는 곳이 여기라 원인 예외를 담아 ERROR로 남긴다
            assertThat(capturePublished().status()).isEqualTo(LiveRunningStatus.RUNNING);
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[러닝] 참가자 상태 갱신 실패: 처리하지 못한 예외 - roomId=" + ROOM_ID + ", userId=" + USER_ID);
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }

    @Test
    @DisplayName("페이스는 마지막 좌표의 값을 싣는다")
    void publishesPaceOfLatestPoint() {
        // given -> 배치가 뒤섞여 와도 순번이 가장 큰 좌표가 최신이다
        List<TrackPoint> points = List.of(trackPoint(1L, 340), trackPoint(0L, 400));

        // when
        updateRunningLocationHandler.handle(command(points));

        // then
        assertThat(capturePublished().currentPaceSecondsPerKm()).isEqualTo(340);
    }

    @Test
    @DisplayName("단말이 페이스를 못 재면 null로 싣는다")
    void publishesNullPaceWhenDeviceCannotMeasure() {
        // given -> 0으로 채우면 받는 쪽이 멈춘 것으로 읽는다
        // when
        updateRunningLocationHandler.handle(command(List.of(trackPoint(0L, null))));

        // then
        assertThat(capturePublished().currentPaceSecondsPerKm()).isNull();
    }

    @Test
    @DisplayName("목표 없는 방이면 목표 거리를 null로 싣는다")
    void publishesNullTargetForRoomWithoutGoal() {
        // given -> 솔로 방은 target_distance가 nullable이다
        // when
        updateRunningLocationHandler.handle(
                new UpdateRunningLocationCommand(USER_ID, ROOM_ID, null, List.of(trackPoint(0L))));

        // then
        assertThat(capturePublished().targetDistanceMeters()).isNull();
    }

    @Test
    @DisplayName("좌표 저장이 실패하면 누적도 발행도 하지 않는다")
    void skipsProgressWhenAppendFails() {
        // given -> 저장 안 된 좌표로 남의 화면에 진행을 알리면 안 된다
        willThrow(new RunningTrackUnavailableException())
                .given(appendRunningTrackPort).append(anyLong(), any(), anyList());

        // when & then -> 예외는 그대로 나가야 클라가 ERROR를 받는다
        assertThatThrownBy(() -> updateRunningLocationHandler.handle(
                command(List.of(trackPoint(0L)))))
                .isInstanceOf(RunningTrackUnavailableException.class);
        verify(saveRunningDistancePort, never()).saveDistance(anyLong(), any(), any());
        verify(publishRunningProgressPort, never()).publish(anyLong(), any());
    }

    @Test
    @DisplayName("누적 거리 읽기에 실패하면 좌표를 저장하지 않고 저장 실패로 알린다")
    void rejectsBatchWhenDistanceLoadFails() {
        // given -> 마지막 일시정지 구간 번호를 모르면 줄어든 번호를 거를 수 없다
        given(loadRunningDistancePort.loadDistance(anyLong(), any()))
                .willThrow(new RuntimeException("redis down"));

        // when & then -> 원본은 클라 로컬 트랙에 남아 재연결로 다시 온다
        assertThatThrownBy(() -> updateRunningLocationHandler.handle(command(List.of(trackPoint(0L)))))
                .isInstanceOf(RunningTrackUnavailableException.class);
        verify(appendRunningTrackPort, never()).append(anyLong(), any(), anyList());
        verify(saveRunningDistancePort, never()).saveDistance(anyLong(), any(), any());
        verify(publishRunningProgressPort, never()).publish(anyLong(), any());
    }

    @Test
    @DisplayName("배치 안에서 일시정지 구간 번호가 줄면 저장·누적·통지 없이 거부한다")
    void rejectsBatchWhosePauseSegmentDecreases() {
        // when & then -> 순번 순으로 1 → 0으로 줄었다
        assertThatThrownBy(() -> updateRunningLocationHandler.handle(command(List.of(
                pausedPoint(0L, 1), pausedPoint(1L, 0)))))
                .isInstanceOf(PauseSegmentDecreasedException.class);
        verify(appendRunningTrackPort, never()).append(anyLong(), any(), anyList());
        verify(saveRunningDistancePort, never()).saveDistance(anyLong(), any(), any());
        verify(publishRunningProgressPort, never()).publish(anyLong(), any());
    }

    @Test
    @DisplayName("마지막으로 반영한 좌표보다 일시정지 구간 번호가 줄면 거부한다")
    void rejectsBatchBelowStoredPauseSegment() {
        // given -> 순번 2까지 반영했고 그때 번호는 1이었다
        TrackPoint previous = pausedPoint(2L, 1);
        given(loadRunningDistancePort.loadDistance(anyLong(), any())).willReturn(
                new RunningDistance(100.0, 2L, 1, previous.latitude(), previous.longitude(),
                        STORED_PACE, null, null));

        // when & then -> 배치 안은 0 → 0으로 멀쩡하지만 이전 배치보다 줄었다
        assertThatThrownBy(() -> updateRunningLocationHandler.handle(command(List.of(
                pausedPoint(3L, 0), pausedPoint(4L, 0)))))
                .isInstanceOf(PauseSegmentDecreasedException.class);
        verify(appendRunningTrackPort, never()).append(anyLong(), any(), anyList());
    }

    @Test
    @DisplayName("재연결 재전송분은 마지막 번호보다 작아도 받는다 -> 이미 반영한 순번이다")
    void acceptsResentPointsWithEarlierPauseSegment() {
        // given -> 순번 2까지 반영했고 그때 번호는 1이었다
        TrackPoint previous = pausedPoint(2L, 1);
        given(loadRunningDistancePort.loadDistance(anyLong(), any())).willReturn(
                new RunningDistance(100.0, 2L, 1, previous.latitude(), previous.longitude(),
                        STORED_PACE, null, null));

        // when -> 재연결한 클라가 처음부터 다시 보낸다
        updateRunningLocationHandler.handle(command(List.of(
                pausedPoint(0L, 0), pausedPoint(1L, 0), pausedPoint(2L, 1), pausedPoint(3L, 1))));

        // then
        verify(appendRunningTrackPort).append(anyLong(), any(), anyList());
        assertThat(captureSaved().lastPauseSegment()).isEqualTo(1);
    }

    @Test
    @DisplayName("누적 거리 읽기 실패를 바꿔 던지는 곳이라 여기서 원인 예외를 담아 ERROR로 남긴다")
    void logsDistanceLoadFailureWhereTranslated() {
        // given -> 어댑터는 던지기만 하고 찍지 않는다. 받는 쪽이 한 번만 찍는다
        LogCapture log = LogCapture.of(UpdateRunningLocationHandler.class);
        given(loadRunningDistancePort.loadDistance(anyLong(), any()))
                .willThrow(new RuntimeException("redis down"));

        try {
            // when -> 업무 예외로 갈아끼우면 원래 원인은 여기서만 보인다
            assertThatThrownBy(() -> updateRunningLocationHandler.handle(command(List.of(trackPoint(0L)))))
                    .isInstanceOf(RunningTrackUnavailableException.class);

            // then
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[러닝] 누적 거리 조회 실패: 처리하지 못한 예외 - roomId=" + ROOM_ID + ", userId=" + USER_ID);
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }

    // 페이스는 발행만 하고 흘려보내면 RUNNING_STARTED 스냅샷이 남의 페이스를 복구할 길이 없다.
    // 누적 거리와 함께 저장해 두는 것이 그 경로다
    @Test
    @DisplayName("마지막으로 반영한 좌표의 페이스를 누적 거리와 함께 저장한다")
    void savesPaceOfLastAccumulatedPoint() {
        // given -> 순번이 커질수록 페이스가 빨라진다
        List<TrackPoint> points = List.of(trackPoint(0L, 360), trackPoint(1L, 350));

        // when
        updateRunningLocationHandler.handle(command(points));

        // then -> 저장과 발행이 같은 값을 봐야 스냅샷과 갱신 통지가 어긋나지 않는다
        assertThat(captureSaved().lastPaceSecondsPerKm()).isEqualTo(350);
        assertThat(capturePublished().currentPaceSecondsPerKm()).isEqualTo(350);
    }

    @Test
    @DisplayName("단말이 페이스를 못 재면 null로 저장한다")
    void savesNullPaceWhenDeviceCannotMeasure() {
        // given -> 속도·방위·케이던스처럼 페이스도 단말이 못 잴 수 있다
        // when
        updateRunningLocationHandler.handle(command(List.of(trackPoint(0L, null))));

        // then -> 0으로 바꿔 저장하면 "못 쟀다"가 "멈춰 있다"로 둔갑한다
        assertThat(captureSaved().lastPaceSecondsPerKm()).isNull();
        assertThat(capturePublished().currentPaceSecondsPerKm()).isNull();
    }

    @Test
    @DisplayName("배치가 통째로 재전송분이면 직전 페이스를 그대로 둔다")
    void keepsStoredPaceWhenBatchIsAllResent() {
        // given -> 재연결하면 클라는 로컬 트랙 전체를 순번 0부터 다시 보낸다
        TrackPoint previous = trackPoint(2L);
        given(loadRunningDistancePort.loadDistance(anyLong(), any())).willReturn(
                new RunningDistance(100.0, 2L, 0, previous.latitude(), previous.longitude(),
                        STORED_PACE, null, null));

        // when -> 0,1,2는 이미 거리에 반영된 순번이다
        updateRunningLocationHandler.handle(
                command(List.of(trackPoint(0L, 300), trackPoint(1L, 310), trackPoint(2L, 320))));

        // then -> 거리에 안 들어간 좌표의 페이스를 최신값으로 삼으면
        // 재연결 직후 화면이 지나간 구간의 속도로 되돌아간다
        assertThat(captureSaved().lastPaceSecondsPerKm()).isEqualTo(STORED_PACE);
        assertThat(capturePublished().currentPaceSecondsPerKm()).isEqualTo(STORED_PACE);
    }

    @Test
    @DisplayName("콤보 판정은 진행 통지 뒤에 한다 — 곁가지라 판정이 느려져도 진행 표시가 늦지 않는다")
    void judgesComboAfterProgress() {
        // when
        updateRunningLocationHandler.handle(command(List.of(trackPoint(0L), trackPoint(1L))));

        // then
        InOrder order = inOrder(appendRunningTrackPort, publishRunningProgressPort, updateRunningComboJudge);
        order.verify(appendRunningTrackPort).append(anyLong(), any(), anyList());
        order.verify(publishRunningProgressPort).publish(anyLong(), any());
        order.verify(updateRunningComboJudge).judge(anyLong(), any(), any());
    }

    @Test
    @DisplayName("콤보 판정에 누적 거리와 함께 관측·이동 여부를 넘긴다")
    void passesObservationAndMovementToCombo() {
        // given -> 첫 배치. 순번 0이 첫 의심점이 되고, 11m 떨어진 순번 1이 반경 밖이라 의심점이 옮겨진다

        // when
        updateRunningLocationHandler.handle(command(List.of(trackPoint(0L), trackPoint(1L))));

        // then -> 누적기가 같은 좌표를 훑으며 낸 값을 그대로 넘긴다
        ArgumentCaptor<RunningComboSignal> captor = ArgumentCaptor.forClass(RunningComboSignal.class);
        verify(updateRunningComboJudge).judge(anyLong(), any(), captor.capture());
        assertThat(captor.getValue().observed()).isTrue();
        assertThat(captor.getValue().moved()).isTrue();
        assertThat(captor.getValue().meters()).isEqualTo(captureSaved().meters());
        assertThat(captor.getValue().pauseCrossed()).isFalse();
    }

    @Test
    @DisplayName("일시정지 경계를 넘은 배치는 콤보 판정에 경계를 넘었다고 넘긴다")
    void passesPauseCrossingToCombo() {
        // when -> 두 좌표 사이에서 일시정지 버튼을 눌렀다
        updateRunningLocationHandler.handle(command(List.of(pausedPoint(0L, 0), pausedPoint(1L, 1))));

        // then -> 일시정지 신호가 유실돼도 이 판정에서 콤보를 끊는 근거다
        ArgumentCaptor<RunningComboSignal> captor = ArgumentCaptor.forClass(RunningComboSignal.class);
        verify(updateRunningComboJudge).judge(anyLong(), any(), captor.capture());
        assertThat(captor.getValue().pauseCrossed()).isTrue();
    }

    @Test
    @DisplayName("재전송분만 온 배치는 콤보를 판정하지 않는다")
    void skipsComboForResentBatch() {
        // given -> 순번 2까지 이미 반영했다
        TrackPoint previous = trackPoint(2L);
        given(loadRunningDistancePort.loadDistance(anyLong(), any())).willReturn(
                new RunningDistance(100.0, 2L, 0, previous.latitude(), previous.longitude(),
                        STORED_PACE, previous.latitude(), previous.longitude()));

        // when
        updateRunningLocationHandler.handle(command(List.of(trackPoint(1L), trackPoint(2L))));

        // then -> 판정하면 속도가 0으로 덮여, 바로 뒤 배치의 밀린 거리가 수백 m/s로 계산된다
        verify(updateRunningComboJudge, never()).judge(anyLong(), any(), any());
    }

    @Test
    @DisplayName("재전송분에 새 좌표가 섞인 배치는 새 좌표만으로 관측·이동을 넘긴다")
    void judgesComboWhenResentBatchHasFreshPoints() {
        // given -> 순번 2까지 이미 반영했다
        TrackPoint previous = trackPoint(2L);
        given(loadRunningDistancePort.loadDistance(anyLong(), any())).willReturn(
                new RunningDistance(100.0, 2L, 0, previous.latitude(), previous.longitude(),
                        STORED_PACE, previous.latitude(), previous.longitude()));

        // when -> 1·2는 재전송분, 3은 11m 떨어진 새 좌표다
        updateRunningLocationHandler.handle(
                command(List.of(trackPoint(1L), trackPoint(2L), trackPoint(3L))));

        // then
        ArgumentCaptor<RunningComboSignal> captor = ArgumentCaptor.forClass(RunningComboSignal.class);
        verify(updateRunningComboJudge).judge(anyLong(), any(), captor.capture());
        assertThat(captor.getValue().observed()).isTrue();
        assertThat(captor.getValue().moved()).isTrue();
        assertThat(captor.getValue().meters()).isEqualTo(captureSaved().meters());
    }

    @Test
    @DisplayName("갱신한 누적 거리와 방의 목표로 종료를 판정한다")
    void judgesFinishWithUpdatedDistance() {
        // given
        List<TrackPoint> points = List.of(trackPoint(0L), trackPoint(1L));

        // when
        updateRunningLocationHandler.handle(command(points));

        // then -> 저장한 값과 같은 누적으로 판정해야 화면의 거리와 종료 시점이 어긋나지 않는다
        double saved = captureSaved().meters();
        verify(updateRunningFinishJudge).judge(
                ROOM_ID, new UserId(USER_ID), TARGET_DISTANCE_METERS, saved);
    }

    @Test
    @DisplayName("판정기가 러닝을 끝내면 끝났다고 돌려준다")
    void returnsFinishedWhenJudgeFinishes() {
        // given
        given(updateRunningFinishJudge.judge(anyLong(), any(), any(), anyDouble()))
                .willReturn(UpdateRunningLocationResult.ofFinished());

        // when
        UpdateRunningLocationResult result =
                updateRunningLocationHandler.handle(command(List.of(trackPoint(0L))));

        // then -> 이걸 보고 presentation이 RUNNING_FINISHED를 보낸다
        assertThat(result.finished()).isTrue();
    }

    @Test
    @DisplayName("판정기가 끝내지 않으면 끝나지 않았다고 돌려준다")
    void returnsNotFinishedWhenJudgeDoesNotFinish() {
        // given
        given(updateRunningFinishJudge.judge(anyLong(), any(), any(), anyDouble()))
                .willReturn(UpdateRunningLocationResult.ofRunning());

        // when
        UpdateRunningLocationResult result =
                updateRunningLocationHandler.handle(command(List.of(trackPoint(0L))));

        // then
        assertThat(result.finished()).isFalse();
    }

    @Test
    @DisplayName("종료 판정은 진행 통지와 콤보 판정 뒤에 한다")
    void judgesFinishLast() {
        // given
        List<TrackPoint> points = List.of(trackPoint(0L), trackPoint(1L));

        // when
        updateRunningLocationHandler.handle(command(points));

        // then -> 목표를 넘은 배치의 진행이 먼저 나가야 방 사람들 화면에도 도달이 보인다
        InOrder order = inOrder(appendRunningTrackPort, publishRunningProgressPort,
                updateRunningComboJudge, updateRunningFinishJudge);
        order.verify(appendRunningTrackPort).append(anyLong(), any(), anyList());
        order.verify(publishRunningProgressPort).publish(anyLong(), any());
        order.verify(updateRunningComboJudge).judge(anyLong(), any(), any());
        order.verify(updateRunningFinishJudge).judge(anyLong(), any(), any(), anyDouble());
    }

    @Test
    @DisplayName("누적 거리를 못 읽으면 종료를 판정하지 않고 저장 실패로 알린다")
    void skipsFinishWhenDistanceLoadFails() {
        // given -> 누적을 모르면 목표를 넘었는지도 모른다
        given(loadRunningDistancePort.loadDistance(anyLong(), any()))
                .willThrow(new RuntimeException("redis down"));

        // when & then -> 끝났다고 답하지 않는다. 재연결로 다시 온 배치가 다시 판정한다
        assertThatThrownBy(() -> updateRunningLocationHandler.handle(command(List.of(trackPoint(0L)))))
                .isInstanceOf(RunningTrackUnavailableException.class);
        verify(updateRunningFinishJudge, never()).judge(anyLong(), any(), any(), anyDouble());
    }
}
