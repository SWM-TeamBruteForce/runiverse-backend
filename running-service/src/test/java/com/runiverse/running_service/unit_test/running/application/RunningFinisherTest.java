package com.runiverse.running_service.unit_test.running.application;

import com.runiverse.running_service.application.running.port.out.RecordRunningMetricPort;
import com.runiverse.running_service.application.running.port.out.FinishLeasePort;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronization;
import com.runiverse.running_service.application.common.port.out.UpdateUserAvgPacePort;
import com.runiverse.running_service.application.running.common.CalorieCalculator;
import com.runiverse.running_service.application.running.common.GoalCheck;
import com.runiverse.running_service.application.running.common.LiveRunningStatusChanger;
import com.runiverse.running_service.application.running.common.RunningFinishProperties;
import com.runiverse.running_service.application.running.common.RunningFinisher;
import com.runiverse.running_service.application.running.common.RunningAvgPaceRecalculator;
import com.runiverse.running_service.application.running.common.RunningFinishSteps;
import com.runiverse.running_service.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_service.application.running.exception.RunningFinishInProgressException;
import com.runiverse.running_service.application.running.exception.RunningTrackUnavailableException;
import com.runiverse.running_service.application.running.exception.RunningNotStartableException;
import com.runiverse.running_service.application.running.exception.RunningRoomNotFoundException;
import com.runiverse.running_service.application.running.port.out.CreateRunningRecordPort;
import com.runiverse.running_service.application.running.port.out.DeleteRunningTrackPort;
import com.runiverse.running_service.application.running.port.out.ExistsRunningPlayerPort;
import com.runiverse.running_service.application.running.port.out.ExistsRunningRecordPort;
import com.runiverse.running_service.application.running.port.out.GpsTrackUpload;
import com.runiverse.running_service.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_service.application.running.port.out.LoadRecentRunningPacesPort;
import com.runiverse.running_service.application.running.port.out.LoadRunningTrackPort;
import com.runiverse.running_service.application.running.port.out.LoadUserWeightPort;
import com.runiverse.running_service.application.running.port.out.LoadWeatherPort;
import com.runiverse.running_service.application.running.port.out.LockRunningPlayerPort;
import com.runiverse.running_service.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_service.application.running.port.out.MarkRunningComboFinishedPort;
import com.runiverse.running_service.application.running.port.out.RecentRunningPace;
import com.runiverse.running_service.application.running.port.out.RunningTrack;
import com.runiverse.running_service.application.running.port.out.SaveGpsTrackPort;
import com.runiverse.running_service.application.running.port.out.StartMatchCooldownPort;
import com.runiverse.running_service.application.running.port.out.TrackPoint;
import com.runiverse.running_service.application.running.port.out.UpdateRunningPlayerPort;
import com.runiverse.running_service.application.running.port.out.UpdateRunningRoomPort;
import com.runiverse.running_service.application.running.port.out.Weather;
import com.runiverse.running_service.application.user.exception.OnboardingNotCompletedException;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.RunningPlayer;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.record.RunningRecord;
import com.runiverse.running_service.domain.running.record.RunningSplit;
import com.runiverse.running_service.domain.running.room.RoomSession;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.RunningRoom.SessionDraft;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_service.domain.user.vo.AvgPace;
import com.runiverse.running_service.support.LogCapture;
import ch.qos.logback.classic.Level;
import com.github.f4b6a3.uuid.UuidCreator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import com.runiverse.running_service.application.running.common.RunningComboArchiver;

import static org.mockito.ArgumentMatchers.anyLong;
import static com.runiverse.running_service.support.TrackFilterFixtures.DEFAULT_PROPERTIES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 종료 단위 테스트")
public class RunningFinisherTest {

    private static final UUID USER_ID = UuidCreator.getTimeOrderedEpoch();
    private static final long PLAYER_ID = 42L;
    private static final long ROOM_ID = 125L;
    private static final int AVG_PACE = 330;                              // 5분 30초/km
    private static final int TARGET = 5_000;
    private static final BigDecimal WEIGHT = new BigDecimal("70.0");
    private static final int CADENCE = 168;
    private static final String LEASE_TOKEN = "lease-token";
    private static final String GPS_TRACK_KEY = "gps-tracks/user/125/2026-08-27.json";
    // 외부 날씨 API가 붙기 전이라 어댑터는 기본값만 돌려준다(DefaultWeatherAdapter)
    private static final Weather WEATHER = new Weather(0, new BigDecimal("15.0"));
    private static final LocalDateTime PAST = LocalDateTime.now().minusMinutes(30);
    private static final LocalDateTime TRACK_START = LocalDateTime.of(2026, 8, 27, 19, 0, 0);
    // TrackDistance와 같은 지구 반경에서 뽑는다 — 어긋나면 의도한 거리와 측정 거리가 벌어져
    // 80% 경계 테스트가 엉뚱한 쪽으로 넘어간다
    private static final double METERS_PER_DEGREE = Math.toRadians(1) * 6_371_008.8;

    // 조기 종료 제재로 매칭 신청이 막히는 기간 — 취소 이탈(match.cooldown)과 따로 둔다
    private static final Duration COOLDOWN = Duration.ofMinutes(20);
    // 운영 설정 그대로 — 페널티 경계는 목표의 80%다
    private static final RunningFinishProperties PROPERTIES = new RunningFinishProperties(
            0.8, 10, 100, 60, 3.0, COOLDOWN);

    @Mock
    private LockRunningRoomPort lockRunningRoomPort;

    @Mock
    private LockRunningPlayerPort lockRunningPlayerPort;

    @Mock
    private LoadRunningTrackPort loadRunningTrackPort;

    @Mock
    private LoadUserWeightPort loadUserWeightPort;

    @Mock
    private LoadWeatherPort loadWeatherPort;

    @Mock
    private SaveGpsTrackPort saveGpsTrackPort;

    @Mock
    private CreateRunningRecordPort createRunningRecordPort;

    @Mock
    private UpdateRunningPlayerPort updateRunningPlayerPort;

    @Mock
    private DeleteRunningTrackPort deleteRunningTrackPort;

    @Mock
    private ExistsRunningPlayerPort existsRunningPlayerPort;

    @Mock
    private ExistsRunningRecordPort existsRunningRecordPort;

    @Mock
    private UpdateRunningRoomPort updateRunningRoomPort;

    @Mock
    private StartMatchCooldownPort startMatchCooldownPort;

    @Mock
    private LoadRecentRunningPacesPort loadRecentRunningPacesPort;

    @Mock
    private UpdateUserAvgPacePort updateUserAvgPacePort;

    // 판정·발행·실패 처리는 LiveRunningStatusChangerTest가 본다 — 여기서는 언제 부르는지만 본다
    @Mock
    private LiveRunningStatusChanger liveRunningStatusChanger;

    // 콤보 저장은 RunningComboArchiverTest가 본다 — 여기서는 방을 닫을 때 어느 쪽을 거는지만 본다
    @Mock
    private RunningComboArchiver runningComboArchiver;

    @Mock
    private MarkRunningComboFinishedPort markRunningComboFinishedPort;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    // 메트릭 이름·태그는 RunningMetricAdapterTest가 본다 — 여기서는 언제 무엇을 알리는지만 본다
    @Mock
    private RecordRunningMetricPort recordRunningMetricPort;

    // 임대 자체는 FinishLeaseRedisAdapterTest가 본다 — 여기서는 기본으로 잡히게 두고, 겹침은 따로 본다
    @Mock
    private FinishLeasePort finishLeasePort;

    @Captor
    private ArgumentCaptor<RunningRecord> recordCaptor;

    @Captor
    private ArgumentCaptor<GpsTrackUpload> uploadCaptor;

    private RunningFinisher finisher;

    // 설정값은 검증 대상이라 mock이 아니라 실제 값을 넣는다 — 0.8 경계가 이 테스트의 주제다
    @BeforeEach
    void setUp() {
        finisher = new RunningFinisher(
                finishLeasePort, // FinishLeasePort
                new RunningFinishSteps(
                        lockRunningRoomPort, // LockRunningRoomPort
                        lockRunningPlayerPort, // LockRunningPlayerPort
                        loadRunningTrackPort, // LoadRunningTrackPort
                        loadUserWeightPort, // LoadUserWeightPort
                        createRunningRecordPort, // CreateRunningRecordPort
                        updateRunningPlayerPort, // UpdateRunningPlayerPort
                        deleteRunningTrackPort, // DeleteRunningTrackPort
                        existsRunningPlayerPort, // ExistsRunningPlayerPort
                        updateRunningRoomPort, // UpdateRunningRoomPort
                        startMatchCooldownPort, // StartMatchCooldownPort
                        existsRunningRecordPort, // ExistsRunningRecordPort
                        // 평균 페이스는 실제 규칙으로 돌려 끝내기가 그대로인지 본다
                        new RunningAvgPaceRecalculator(loadRecentRunningPacesPort, updateUserAvgPacePort),
                        liveRunningStatusChanger, // LiveRunningStatusChanger
                        runningComboArchiver, // RunningComboArchiver
                        markRunningComboFinishedPort, // MarkRunningComboFinishedPort
                        eventPublisher, // ApplicationEventPublisher
                        PROPERTIES, // RunningFinishProperties
                        DEFAULT_PROPERTIES, // TrackFilterProperties
                        recordRunningMetricPort), // RecordRunningMetricPort
                saveGpsTrackPort, // SaveGpsTrackPort
                loadWeatherPort, // LoadWeatherPort
                PROPERTIES, // RunningFinishProperties
                recordRunningMetricPort);
        // 이 클래스의 트랙은 대부분 유효 러닝을 통과해 기록이 남는다 —
        // 기록 없이 닫히는 경우만 개별 테스트가 뒤집는다
        lenient().when(existsRunningRecordPort.existsInRoom(new RunningRoomId(ROOM_ID)))
                .thenReturn(true);
        lenient().when(finishLeasePort.tryAcquire(anyLong(), any())).thenReturn(Optional.of(LEASE_TOKEN));
    }

    // 종료 시각이 찍힌 참가자 = 이미 확정이 끝난 참가자다(deleted_at이 곧 종료 표시)
    private static RunningPlayer player(RunningPlayerStatus status, LocalDateTime deletedAt) {
        return RunningPlayer.builder()
                .runningPlayerId(PLAYER_ID)
                .userId(USER_ID)
                .status(status)
                .avgPace(AVG_PACE)
                .targetDistance(TARGET)
                .startAt(PAST)
                .deletedAt(deletedAt)
                .build();
    }

    private static RunningRoom room(RunningRoomType type, Integer targetDistance) {
        return room(type, targetDistance, RunningRoomStatus.STARTED);
    }

    private static RunningRoom room(RunningRoomType type, Integer targetDistance,
                                    RunningRoomStatus status) {
        return room(type, targetDistance, status,
                type == RunningRoomType.SOLO ? 1 : 2);
    }

    private static RunningRoom room(RunningRoomType type, Integer targetDistance,
                                    RunningRoomStatus status, int currentPlayerCount) {
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(type)
                .status(status)
                // 종료 상태는 닫힌 시각이 있어야 복원된다
                .closeAt(status.isTerminal() ? PAST.plusMinutes(1) : null)
                .startAt(PAST)
                .targetDistance(targetDistance)
                .avgPace(AVG_PACE)
                .currentPlayerCount(currentPlayerCount)
                .maxPlayerCount(type == RunningRoomType.SOLO ? 1 : 4)
                .sessions(List.of(new SessionDraft(
                        new UserId(USER_ID), new RunningPlayerId(PLAYER_ID), 0, true)))
                .build();
    }

    // 북쪽으로 초당 stepMeters씩 달리는 트랙 — (count - 1) * step 미터가 실측 거리다
    private static RunningTrack track(int count, double stepMeters) {
        return track(count, stepMeters, CADENCE);
    }

    // 케이던스는 기기가 안 주면 null이다 — 그때 기록의 avg_cadence도 비어야 한다
    private static RunningTrack track(int count, double stepMeters, Integer cadenceSpm) {
        List<TrackPoint> points = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            points.add(new TrackPoint(i, 37.5 + i * stepMeters / METERS_PER_DEGREE, 127.0,
                    null, 5.0, null, null, cadenceSpm, null, TRACK_START.plusSeconds(i), 0));
        }
        return new RunningTrack("raw", points);
    }

    private void givenPlayer(RunningPlayer player) {
        given(lockRunningPlayerPort.lockInRoom(new RunningRoomId(ROOM_ID), new UserId(USER_ID)))
                .willReturn(Optional.ofNullable(player));
    }

    private void givenRoom(RunningRoom room) {
        given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room));
    }

    private void givenTrack(RunningTrack track) {
        given(loadUserWeightPort.loadWeightKg(new UserId(USER_ID))).willReturn(Optional.of(WEIGHT));
        given(loadRunningTrackPort.load(ROOM_ID, new UserId(USER_ID))).willReturn(track);
        // 기록을 만들 수 있는 트랙일 때만 업로드·날씨를 탄다 — 빈 트랙에 미리 깔면 미사용 스텁이 된다
        if (!track.isEmpty()) {
            given(saveGpsTrackPort.save(any())).willReturn(GPS_TRACK_KEY);
            given(loadWeatherPort.load(anyDouble(), anyDouble(), any())).willReturn(WEATHER);
        }
    }

    private RunningRecord savedRecord() {
        verify(createRunningRecordPort).create(recordCaptor.capture());
        return recordCaptor.getValue();
    }

    // 그 시점 거리로 바로 확정하는 종료 — 조기 종료를 고른 사용자와 강제 종료 시각이 이 경로다.
    // 확정 거리가 모자랄 때 미루는 forced=false는 아래 자동·사용자 종료 미루기 테스트가 따로 본다
    private void finish() {
        finisher.finish(ROOM_ID, USER_ID, true);
    }

    @Test
    @DisplayName("참가자를 방보다 먼저 잠근다")
    void locksPlayerBeforeRoom() {
        // given -> 시작·취소·강제 종료가 모두 참가자 → 방 순이라, 반대로 잡으면 교착에 빠진다
        givenPlayer(player(RunningPlayerStatus.RUNNING, null));
        givenRoom(room(RunningRoomType.MATCH, TARGET));
        givenTrack(track(1_801, 2.8));

        // when
        finish();

        // then
        InOrder inOrder = inOrder(lockRunningPlayerPort, lockRunningRoomPort);
        inOrder.verify(lockRunningPlayerPort).lockInRoom(new RunningRoomId(ROOM_ID), new UserId(USER_ID));
        inOrder.verify(lockRunningRoomPort).lockById(new RunningRoomId(ROOM_ID));
    }

    @Nested
    @DisplayName("멱등 테스트")
    class IdempotencyTest {

        @Test
        @DisplayName("이미 완주 확정된 참가자는 다시 확정하지 않고 넘어간다")
        void skipsAlreadyCompletedPlayer() {
            // given -> 앞선 요청이나 타임아웃이 먼저 확정해 둔 상태
            givenPlayer(player(RunningPlayerStatus.COMPLETED, PAST.plusMinutes(20)));

            // when & then -> 도메인 상태 전이를 다시 시도하면 500이 된다
            assertThatCode(RunningFinisherTest.this::finish).doesNotThrowAnyException();
            verifyNoInteractions(updateRunningPlayerPort);
        }

        @Test
        @DisplayName("이미 이탈 확정된 참가자도 같은 경로를 탄다")
        void skipsAlreadyLeftPlayer() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING_LEFT_PENALTY, PAST.plusMinutes(10)));

            // when & then
            assertThatCode(RunningFinisherTest.this::finish).doesNotThrowAnyException();
            verifyNoInteractions(updateRunningPlayerPort);
        }

        @Test
        @DisplayName("확정을 건너뛰어도 로컬 트랙 정리를 위해 버퍼는 비운다")
        void deletesTrackOnRepeatedFinish() {
            // given
            givenPlayer(player(RunningPlayerStatus.COMPLETED, PAST.plusMinutes(20)));

            // when -> 클라가 ack를 못 받아 다시 보낸 상황
            finish();

            // then -> 여기서 안 지우면 재전송 클라의 버퍼가 TTL까지 남는다
            verify(deleteRunningTrackPort).delete(ROOM_ID, new UserId(USER_ID));
        }
    }

    @Nested
    @DisplayName("상태 확정 테스트")
    class StatusTest {

        @Test
        @DisplayName("목표 거리를 채우면 완주다")
        void completesWhenTargetReached() {
            // given -> 약 5,040m를 뛰어 목표를 넘겼다
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
            assertThat(player.getDeletedAt()).isPresent();
        }

        @Test
        @DisplayName("목표의 80%를 채운 조기 종료는 페널티가 없다")
        void leavesWithoutPenaltyAtRatioBoundary() {
            // given -> 4,002.5m를 뛰어 구간 경계가 정확히 4,000m에서 끊긴다 = 목표의 80%
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_602, 2.5));

            // when
            finish();

            // then -> 경계값은 페널티가 아니다(비율 미만일 때만 제재)
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
        }

        @Test
        @DisplayName("목표의 80%에 못 미치면 페널티가 붙는다")
        void leavesWithPenaltyBelowRatio() {
            // given -> 3,992.5m를 뛰어 3,990m에서 끊긴다 = 79.8%로 경계 바로 아래
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_598, 2.5));

            // when
            finish();

            // then
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_PENALTY);
        }

        @Test
        @DisplayName("제재 대상이면 매칭 쿨다운을 건다")
        void startsMatchCooldownOnPenalty() {
            // given -> 3,990m = 79.8%로 경계 바로 아래. 동료가 있는 방이다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_598, 2.5));

            // when
            finish();

            // then -> 근거는 status에 남고 "지금 막혀 있나"는 Redis TTL이 답한다.
            //         기간은 취소 이탈과 따로 설정한다(running-finish.cooldown)
            verify(startMatchCooldownPort).start(new UserId(USER_ID), COOLDOWN);
        }

        @Test
        @DisplayName("1인 확정 방에서는 비율이 미달이어도 제재하지 않는다")
        void exemptsSoleRunnerFromPenalty() {
            // given -> 아무도 안 붙어 혼자 확정된 방이다. 곤란해지는 상대가 없다
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET, RunningRoomStatus.STARTED, 1));
            givenTrack(track(1_598, 2.5));

            // when
            finish();

            // then
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
            verifyNoInteractions(startMatchCooldownPort);
        }

        @Test
        @DisplayName("초대 방에서는 동료가 있고 비율이 미달이어도 제재하지 않는다")
        void exemptsInviteRoomFromPenalty() {
            // given -> 매칭 방이면 제재되는 조건(2인 이상·79.8%)을 그대로 두고 방 종류만 바꾼다.
            //          제재는 모르는 사람끼리 모이는 매칭의 약속 장치라 친구끼리인 초대 방에는 없다
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.INVITE, TARGET));
            givenTrack(track(1_598, 2.5));

            // when
            finish();

            // then
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
            verifyNoInteractions(startMatchCooldownPort);
        }

        @Test
        @DisplayName("완주하면 쿨다운을 걸지 않는다")
        void doesNotStartCooldownOnComplete() {
            // given -> 목표를 채운 러닝
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(2_001, 2.5));

            // when
            finish();

            // then
            verifyNoInteractions(startMatchCooldownPort);
        }

        @Test
        @DisplayName("기록을 만들 수 없는 트랙이면 실제 거리를 0으로 판정한다")
        void treatsUnusableTrackAsZeroDistance() {
            // given -> 좌표가 하나도 안 올라온 러닝
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(new RunningTrack("", List.of()));

            // when -> 상태는 확정한다. 기록만 남기지 않는다
            finish();

            // then
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_PENALTY);
        }

        @Test
        @DisplayName("목표가 없는 솔로 러닝은 사용자가 끝내면 완주다")
        void completesSoloWithoutTarget() {
            // given -> 솔로 방은 target_distance가 null이라 비율을 잴 분모가 없다
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.SOLO, null));
            givenTrack(track(1_601, 2.5));

            // when
            finish();

            // then
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        }

        @Test
        @DisplayName("확정한 참가자는 되돌려 쓰고 트랙 버퍼를 비운다")
        void writesBackPlayerAndClearsTrack() {
            // given
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 이 호출이 빠지면 상태 전이가 통째로 사라진다
            verify(updateRunningPlayerPort).update(player);
            verify(deleteRunningTrackPort).delete(ROOM_ID, new UserId(USER_ID));
        }
    }

    @Nested
    @DisplayName("기록 저장 테스트")
    class RecordTest {

        // 각 케이스는 같은 러닝(목표를 넘겨 뛴 5,040m)에서 한 측면씩만 본다
        private RunningRecord finishAndCapture(RunningTrack track) {
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track);
            finish();
            return savedRecord();
        }

        @Test
        @DisplayName("확정 지표가 그대로 기록이 된다")
        void savesConfirmedMetrics() {
            // when
            RunningRecord record = finishAndCapture(track(1_801, 2.8));

            // then -> 목표를 넘겨 뛰었으므로 목표 지점에서 끊긴다
            assertThat(record.getTotalDistance().meters()).isEqualTo(TARGET);
            assertThat(record.getSplits()).hasSize(TARGET / PROPERTIES.splitDistanceMeters());
            assertThat(record.getSegments()).singleElement()
                    .satisfies(segment -> assertThat(segment.getRoutePolyline().value()).isNotBlank());
            assertThat(record.getGpsTrackKey().value()).isEqualTo(GPS_TRACK_KEY);
        }

        @Test
        @DisplayName("총 시간은 구간 시간의 합이다")
        void totalDurationEqualsSumOfSplits() {
            // when
            RunningRecord record = finishAndCapture(track(1_801, 2.8));

            // then -> total_duration은 구간 duration의 합이다
            assertThat(record.getTotalDuration().seconds()).isEqualTo(
                    record.getSplits().stream()
                            .mapToInt(split -> split.getDuration().seconds())
                            .sum());
        }

        @Test
        @DisplayName("칼로리는 구간 합이 아니라 확정 거리·시간으로 낸다")
        void caloriesComeFromConfirmedMetrics() {
            // when
            RunningRecord record = finishAndCapture(track(1_801, 2.8));

            // then -> 구간 합은 구간마다 반올림돼 총합과 어긋난다
            assertThat(record.getTotalCalories().kcal()).isEqualTo(CalorieCalculator.kcal(
                    record.getAvgPace().secondsPerKm(),
                    record.getTotalDuration().seconds(),
                    WEIGHT));
        }

        @Test
        @DisplayName("케이던스는 구간 시간으로 가중 평균한다")
        void avgCadenceIsDurationWeighted() {
            // given -> 모든 좌표가 같은 케이던스면 가중해도 그 값이다
            RunningRecord record = finishAndCapture(track(1_801, 2.8));

            // then
            assertThat(record.getAvgCadence()).isPresent();
            assertThat(record.getAvgCadence().orElseThrow().stepsPerMinute()).isEqualTo(CADENCE);
        }

        @Test
        @DisplayName("케이던스를 주지 않는 기기면 비워 둔다")
        void avgCadenceIsEmptyWithoutSensor() {
            // given -> 선택 항목이라 표본이 없으면 null이다
            RunningRecord record = finishAndCapture(track(1_801, 2.8, null));

            // then
            assertThat(record.getAvgCadence()).isEmpty();
        }

        @Test
        @DisplayName("날씨는 출발 지점·출발 시각으로 조회한다")
        void loadsWeatherAtOrigin() {
            // when
            RunningRecord record = finishAndCapture(track(1_801, 2.8));

            // then
            verify(loadWeatherPort).load(37.5, 127.0, record.getPeriod().startAt());
            assertThat(record.getWeatherCode().value()).isEqualTo(WEATHER.code());
            assertThat(record.getTemperature().celsius()).isEqualByComparingTo(WEATHER.temperature());
        }

        @Test
        @DisplayName("S3에는 압축 원본을 그대로 올린다")
        void uploadsRawTrack() {
            // when
            RunningRecord record = finishAndCapture(track(1_801, 2.8));

            // then -> 목표 이후 좌표까지 남기는 것이 원본 트랙의 역할이다
            verify(saveGpsTrackPort).save(uploadCaptor.capture());
            GpsTrackUpload upload = uploadCaptor.getValue();
            assertThat(upload.raw()).isEqualTo("raw");
            assertThat(upload.runningRoomId()).isEqualTo(ROOM_ID);
            assertThat(upload.userId()).isEqualTo(USER_ID);
            assertThat(upload.startAt()).isEqualTo(record.getPeriod().startAt());
            assertThat(upload.endAt()).isEqualTo(record.getPeriod().endAt());
        }

        @Test
        @DisplayName("기록을 만들 수 없는 트랙이면 업로드도 저장도 하지 않는다")
        void skipsRecordWhenTrackUnusable() {
            // given -> 좌표가 하나도 안 올라온 러닝
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(new RunningTrack("", List.of()));

            // when
            finish();

            // then -> 상태만 확정하고 기록은 남기지 않는다
            verifyNoInteractions(saveGpsTrackPort, loadWeatherPort, createRunningRecordPort);
        }

        @Test
        @DisplayName("구간은 1번부터 이어지고 경로 인덱스가 맞물린다")
        void splitsAreSequential() {
            // when
            RunningRecord record = finishAndCapture(track(1_801, 2.8));

            // then -> 도메인이 검증하는 불변이라 여기서 깨지면 저장 자체가 막힌다
            List<RunningSplit> splits = record.getSplits();
            assertThat(splits.get(0).getSplitNumber().value()).isEqualTo(1);
            assertThat(splits.get(0).getRouteRange().startIndex()).isZero();
            assertThat(splits.get(splits.size() - 1).getRouteRange().endIndex())
                    .isEqualTo(splits.size());
        }
    }

    @Nested
    @DisplayName("방 마감 테스트")
    class CloseRoomTest {

        private RunningRoom finishIn(RunningRoom room) {
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room);
            givenTrack(track(1_801, 2.8));
            finish();
            return room;
        }

        // 러닝이 끝나면 자리를 비운다 — 인원은 그대로 두고 is_connected만 내린다(erd)
        private RoomSession sessionOf(RunningRoom room) {
            return room.getSessions().stream()
                    .filter(session -> session.isSameUser(new UserId(USER_ID)))
                    .findFirst()
                    .orElseThrow();
        }

        @Test
        @DisplayName("아직 뛰는 참가자가 있으면 방을 닫지 않는다")
        void keepsRoomOpenWhileOthersRun() {
            // given -> 4인 방에서 나만 먼저 끝냈다
            given(existsRunningPlayerPort.existsRunning(new RunningRoomId(ROOM_ID)))
                    .willReturn(true);

            // when
            RunningRoom room = finishIn(room(RunningRoomType.MATCH, TARGET));

            // then -> 방은 열려 있지만 내 세션은 끊겨 저장돼야 한다
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
            assertThat(sessionOf(room).isConnected()).isFalse();
            verify(updateRunningRoomPort).update(room);
        }

        @Test
        @DisplayName("전원이 종료되면 방이 닫힌다")
        void closesRoomWhenLastPlayerFinishes() {
            // given -> existsRunning이 false = 남은 사람이 없다

            // when
            RunningRoom room = finishIn(room(RunningRoomType.MATCH, TARGET));

            // then -> 상태와 닫힌 시각이 함께 확정된다
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
            assertThat(room.getCloseAt()).isPresent();
            verify(updateRunningRoomPort).update(room);
        }

        @Test
        @DisplayName("방을 FINISHED로 닫으면 콤보 저장을 커밋 뒤로 건다")
        void archivesCombosWhenRoomFinishes() {
            // when
            finishIn(room(RunningRoomType.MATCH, TARGET));

            // then -> 같은 트랜잭션에서 저장하면 콤보 실패가 이 종료까지 롤백시킨다
            verify(runningComboArchiver).archiveAfterCommit(ROOM_ID);
            verify(runningComboArchiver, never()).discardAfterCommit(anyLong());
        }

        @Test
        @DisplayName("아직 뛰는 참가자가 있으면 콤보를 건드리지 않는다")
        void leavesCombosWhileOthersRun() {
            // given
            given(existsRunningPlayerPort.existsRunning(new RunningRoomId(ROOM_ID)))
                    .willReturn(true);

            // when
            finishIn(room(RunningRoomType.MATCH, TARGET));

            // then -> 남은 사람의 콤보는 아직 바뀐다
            verifyNoInteractions(runningComboArchiver);
        }

        @Test
        @DisplayName("남은 자리 없이 닫힌 방은 즉시 강제 종료를 요청하지 않는다")
        void doesNotRequestForceFinishWhenNobodyRemains() {
            // when
            finishIn(room(RunningRoomType.MATCH, TARGET));

            // then
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("혼자 뛴 방도 CANCELLED가 아니라 FINISHED다")
        void closesSoloRoomAsFinished() {
            // when
            RunningRoom room = finishIn(room(RunningRoomType.SOLO, null));

            // then -> CANCELLED로 닫으면 terminal이라 결과 조회 경로가 무너진다
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
        }

        @Test
        @DisplayName("강제 종료가 먼저 닫은 방은 다시 건드리지 않는다")
        void skipsAlreadyClosedRoom() {
            // given -> 참가자는 아직 RUNNING인데 방만 닫혀 있는 상태
            RunningRoom room = finishIn(
                    room(RunningRoomType.MATCH, TARGET, RunningRoomStatus.FINISHED));

            // then -> finish()를 다시 부르면 도메인 예외라 남은 사람을 세지도 않는다.
            //         다만 세션 종료는 저장돼야 한다
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
            assertThat(sessionOf(room).isConnected()).isFalse();
            verifyNoInteractions(existsRunningPlayerPort);
            verify(updateRunningRoomPort).update(room);
        }

        @Test
        @DisplayName("기록이 하나도 없는 방은 CANCELLED로 닫는다")
        void cancelsRoomWithoutAnyRecord() {
            // given -> 시작만 눌렀거나 몇십 미터 만에 그만둬 아무도 유효 러닝 판정을 통과하지 못했다
            given(existsRunningRecordPort.existsInRoom(new RunningRoomId(ROOM_ID)))
                    .willReturn(false);

            // when
            RunningRoom room = finishIn(room(RunningRoomType.MATCH, TARGET));

            // then -> 완료로 남기지 않는다. 닫힌 시각은 FINISHED와 같게 함께 찍힌다
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
            assertThat(room.getCloseAt()).isPresent();
            // 남길 기록이 없어 콤보도 저장하지 않고 상태만 지운다
            verify(runningComboArchiver).discardAfterCommit(ROOM_ID);
            verify(runningComboArchiver, never()).archiveAfterCommit(anyLong());
        }

        @Test
        @DisplayName("참가자 갱신을 반영한 뒤에 남은 사람을 센다")
        void countsRunnersAfterPlayerUpdate() {
            // when
            finishIn(room(RunningRoomType.MATCH, TARGET));

            // then -> 순서가 뒤집히면 방금 끝낸 자신이 RUNNING으로 잡혀 혼자 뛴 방이 안 닫힌다
            InOrder order = inOrder(updateRunningPlayerPort, existsRunningPlayerPort);
            order.verify(updateRunningPlayerPort).update(any());
            order.verify(existsRunningPlayerPort).existsRunning(new RunningRoomId(ROOM_ID));
        }
    }

    @Nested
    @DisplayName("거부 테스트")
    class RejectTest {

        @Test
        @DisplayName("이 방의 참가자가 아니면 거부한다")
        void rejectNonRoomPlayer() {
            // given -> 남의 방 번호를 실어 보냈다
            givenPlayer(null);

            // when & then
            assertThatThrownBy(RunningFinisherTest.this::finish)
                    .isInstanceOf(NotRoomPlayerException.class);
            verifyNoInteractions(updateRunningPlayerPort, deleteRunningTrackPort);
        }

        @Test
        @DisplayName("RUNNING_START를 거치지 않은 참가자는 확정할 러닝이 없다")
        void rejectNotStartedPlayer() {
            // given -> 배정만 받고 시작 메시지는 보내지 않았다
            givenPlayer(player(RunningPlayerStatus.JOINED, null));

            // when & then -> 도메인 예외로 새면 500이라 여기서 거른다
            assertThatThrownBy(RunningFinisherTest.this::finish)
                    .isInstanceOf(RunningNotStartableException.class);
            verifyNoInteractions(updateRunningPlayerPort, deleteRunningTrackPort);
        }

        @Test
        @DisplayName("참가자는 있는데 방이 없으면 거부한다")
        void rejectUnknownRoom() {
            // given -> 목표 거리를 정하는 쪽이 방이라 방 없이는 판정할 수 없다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID)))
                    .willReturn(Optional.empty());

            // when & then
            assertThatThrownBy(RunningFinisherTest.this::finish)
                    .isInstanceOf(RunningRoomNotFoundException.class);
            verifyNoInteractions(updateRunningPlayerPort, deleteRunningTrackPort);
        }

        @Test
        @DisplayName("체중이 없으면 온보딩을 마치지 않은 사용자다")
        void rejectWithoutWeight() {
            // given -> 온보딩은 몸무게가 필수라 여기까지 오면 데이터가 어긋난 것이다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadUserWeightPort.loadWeightKg(new UserId(USER_ID))).willReturn(Optional.empty());

            // when & then -> 칼로리를 지어내느니 확정을 멈춘다
            assertThatThrownBy(RunningFinisherTest.this::finish)
                    .isInstanceOf(OnboardingNotCompletedException.class);
            verifyNoInteractions(updateRunningPlayerPort, deleteRunningTrackPort);
        }
    }

    @Nested
    @DisplayName("평균 페이스 갱신 테스트")
    class AvgPaceUpdateTest {

        // 핸들러의 AVG_PACE_SAMPLE_SIZE와 같아야 한다 — 어긋나면 스텁이 안 물린다
        private static final int SAMPLE_SIZE = 5;

        // 조회 결과에는 방금 만든 기록도 포함된다 — 어댑터가 같은 트랜잭션에서 다시 읽기 때문이다
        private void givenRecent(RecentRunningPace... recent) {
            given(loadRecentRunningPacesPort.loadRecent(new UserId(USER_ID), SAMPLE_SIZE))
                    .willReturn(List.of(recent));
        }

        private static RecentRunningPace pace(int meters, int seconds) {
            return new RecentRunningPace(meters, seconds);
        }

        // 기록이 남는 평범한 완주 — 갱신은 이 경로에서만 일어난다
        private void finishWithRecord() {
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));
            finish();
        }

        @Test
        @DisplayName("최근 기록이 5건에 못 미치면 갱신하지 않는다")
        void skipsUpdateBelowSampleSize() {
            // given -> 방금 만든 기록까지 네 건뿐이다
            givenRecent(pace(5_000, 1_500), pace(5_000, 1_500),
                    pace(5_000, 1_500), pace(5_000, 1_500));

            // when
            finishWithRecord();

            // then -> 한두 번의 실측으로 갈아치우면 컨디션 나쁜 하루가 실력이 된다.
            //         온보딩 입력값을 그대로 둔다
            verifyNoInteractions(updateUserAvgPacePort);
        }

        @Test
        @DisplayName("5건이 차면 거리 합과 시간 합으로 다시 낸다")
        void updatesFromRecentFive() {
            // given -> 21,000m를 6,400초에 뛰었다 → 304초/km
            givenRecent(pace(10_000, 3_000), pace(5_000, 1_500),
                    pace(3_000, 900), pace(2_000, 600), pace(1_000, 400));

            // when
            finishWithRecord();

            // then -> 기록별 페이스의 산술 평균은 320초다. 짧은 1km가 값을 끌고 가지 않는다
            verify(updateUserAvgPacePort).updateAvgPace(new UserId(USER_ID), new AvgPace(304));
        }

        @Test
        @DisplayName("온보딩 페이스 범위를 넘기면 경계로 맞춘다")
        void clampsToOnboardingRange() {
            // given -> 다섯 건 모두 2,000초/km. 기록 페이스는 3,600까지 허용하지만
            //          user_onboardings.avg_pace는 1,800이 상한이다
            givenRecent(pace(1_000, 2_000), pace(1_000, 2_000), pace(1_000, 2_000),
                    pace(1_000, 2_000), pace(1_000, 2_000));

            // when
            finishWithRecord();

            // then -> 갱신을 포기하지 않고 경계를 적는다. 그대로 넣으면 CHECK 제약에 걸린다
            verify(updateUserAvgPacePort).updateAvgPace(new UserId(USER_ID), new AvgPace(1_800));
        }

        @Test
        @DisplayName("기록을 만들지 못한 종료는 조회조차 하지 않는다")
        void skipsEntirelyWithoutRecord() {
            // given -> 좌표가 하나도 안 올라온 러닝 — 표본이 늘지 않았다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(new RunningTrack("", List.of()));

            // when
            finish();

            // then
            verifyNoInteractions(loadRecentRunningPacesPort, updateUserAvgPacePort);
        }
    }

    @Nested
    @DisplayName("화면 상태 테스트")
    class LiveStatusTest {

        @Test
        @DisplayName("확정하면 방의 목표 거리와 함께 FINISHED로 바꾼다")
        void marksFinished() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 이후로는 끊김·늦은 좌표가 와도 상대 화면에 FINISHED 그대로다
            verify(liveRunningStatusChanger).change(
                    ROOM_ID, new UserId(USER_ID), TARGET, LiveRunningStatus.FINISHED);
        }

        @Test
        @DisplayName("기록 없이 상태만 확정해도 FINISHED로 바꾼다")
        void marksFinishedWithoutRecord() {
            // given -> 좌표를 한 번도 못 받은 러닝. 기록은 없어도 러닝은 끝났다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(new RunningTrack("[]", List.of()));
            lenient().when(existsRunningRecordPort.existsInRoom(new RunningRoomId(ROOM_ID)))
                    .thenReturn(false);

            // when
            finish();

            // then
            verify(liveRunningStatusChanger).change(
                    ROOM_ID, new UserId(USER_ID), TARGET, LiveRunningStatus.FINISHED);
        }

        @Test
        @DisplayName("목표 없는 솔로 방이면 목표 거리를 null로 넘긴다")
        void passesNullTargetForSoloRoom() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.SOLO, null));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then
            verify(liveRunningStatusChanger).change(
                    ROOM_ID, new UserId(USER_ID), null, LiveRunningStatus.FINISHED);
        }

        @Test
        @DisplayName("이미 확정된 참가자의 재요청에는 다시 알리지 않는다")
        void skipsAlreadyFinished() {
            // given -> 첫 확정 때 이미 FINISHED를 썼다
            givenPlayer(player(RunningPlayerStatus.COMPLETED, PAST.plusMinutes(20)));

            // when
            finish();

            // then
            verifyNoInteractions(liveRunningStatusChanger);
        }

        @Test
        @DisplayName("트랜잭션 동기화가 활성이면 커밋 뒤에 알린다")
        void marksFinishedOnlyAfterCommit() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));
            TransactionSynchronizationManager.initSynchronization();
            try {
                // when
                finish();

                // then -> 롤백될 종료를 FINISHED로 알리면 되돌릴 길이 없다
                verifyNoInteractions(liveRunningStatusChanger);

                // when -> 커밋 성공을 흉내 낸다
                TransactionSynchronizationManager.getSynchronizations()
                        .forEach(TransactionSynchronization::afterCommit);

                // then
                verify(liveRunningStatusChanger).change(
                        ROOM_ID, new UserId(USER_ID), TARGET, LiveRunningStatus.FINISHED);
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        @DisplayName("롤백되면 FINISHED로 알리지 않는다")
        void skipsOnRollback() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));
            TransactionSynchronizationManager.initSynchronization();
            try {
                finish();

                // when -> 커밋 실패를 흉내 낸다
                TransactionSynchronizationManager.getSynchronizations().forEach(synchronization ->
                        synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

                // then -> 참가자는 여전히 RUNNING이다. 재시도가 다시 확정한다
                verifyNoInteractions(liveRunningStatusChanger);
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }
    }

    @Nested
    @DisplayName("콤보 끊기 테스트")
    class ComboBreakTest {

        @Test
        @DisplayName("아직 뛰는 참가자가 있으면 커밋 뒤에 종료 표시를 남긴다")
        void marksComboFinishedAfterCommit() {
            // given -> 나만 먼저 끝냈다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));
            given(existsRunningPlayerPort.existsRunning(new RunningRoomId(ROOM_ID)))
                    .willReturn(true);
            TransactionSynchronizationManager.initSynchronization();
            try {
                // when
                finish();

                // then -> 롤백될 종료로 콤보를 끊으면 되돌릴 길이 없다
                verifyNoInteractions(markRunningComboFinishedPort);

                // when -> 커밋 성공을 흉내 낸다
                TransactionSynchronizationManager.getSynchronizations()
                        .forEach(TransactionSynchronization::afterCommit);

                // then -> 표시가 없으면 끝낸 사람은 관측 없음(보류)이라 상대 화면에 콤보가 남는다
                verify(markRunningComboFinishedPort).markFinished(ROOM_ID, new UserId(USER_ID));
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        @DisplayName("방이 닫히면 종료 표시를 남기지 않는다")
        void skipsWhenRoomCloses() {
            // given -> 마지막 한 명이 끝냈다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 볼 사람이 없고, 콤보 상태는 방 닫힘이 지운다
            verifyNoInteractions(markRunningComboFinishedPort);
        }

        @Test
        @DisplayName("종료 표시를 못 남겨도 던지지 않고 ERROR로 남긴다")
        void swallowsMarkFailure() {
            // given
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));
            given(existsRunningPlayerPort.existsRunning(new RunningRoomId(ROOM_ID)))
                    .willReturn(true);
            willThrow(new IllegalStateException("redis down"))
                    .given(markRunningComboFinishedPort).markFinished(ROOM_ID, new UserId(USER_ID));
            LogCapture log = LogCapture.of(RunningFinishSteps.class);

            try {
                // when -> 콤보는 곁가지다. 종료는 이미 확정됐다
                assertThatCode(RunningFinisherTest.this::finish).doesNotThrowAnyException();

                // then
                assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
                assertThat(log.messages(Level.ERROR)).containsExactly(
                        "[러닝] 종료 참가자 콤보 끊기 실패: 처리하지 못한 예외 - roomId=" + ROOM_ID
                                + ", userId=" + USER_ID);
                assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
            } finally {
                log.stop();
            }
        }
    }

    @Nested
    @DisplayName("확정 거리 미달 시 미루기 테스트")
    class GoalCheckTest {

        // 약 4,760m를 달린 뒤 제자리에서 2분 동안 3m씩 흔들린다 — 흔들림까지 더한 누적은 5km를 넘지만
        // 필터가 정지로 빼면 목표에 못 미친다
        private RunningTrack jitteredTrack() {
            List<TrackPoint> points = new ArrayList<>();
            int running = 1_700;
            for (int i = 0; i < running; i++) {
                points.add(new TrackPoint(i, 37.5 + i * 2.8 / METERS_PER_DEGREE, 127.0,
                        null, 5.0, null, null, CADENCE, null, TRACK_START.plusSeconds(i), 0));
            }
            double stopLatitude = 37.5 + (running - 1) * 2.8 / METERS_PER_DEGREE;
            double metersPerDegreeLongitude = METERS_PER_DEGREE * Math.cos(Math.toRadians(37.5));
            for (int i = 1; i <= 120; i++) {
                double east = i % 2 == 0 ? 3.0 : -3.0;
                points.add(new TrackPoint(running - 1 + i, stopLatitude,
                        127.0 + east / metersPerDegreeLongitude, null, 5.0, null, null, CADENCE, null,
                        TRACK_START.plusSeconds(running - 1 + i), 0));
            }
            return new RunningTrack("raw", points);
        }

        @Test
        @DisplayName("확정 거리도 목표 이상이면 완주로 확정하고 끝냈다고 답한다")
        void completesWhenConfirmedDistanceReachesTarget() {
            // given -> 약 5,040m
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            GoalCheck check = finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then
            assertThat(check.finished()).isTrue();
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        }

        @Test
        @DisplayName("확정 거리가 목표에 못 미치면 아무것도 바꾸지 않고 남은 거리를 답한다")
        void leavesEverythingWhenConfirmedDistanceFallsShort() {
            // given -> 기록을 만들지 않으므로 업로드·날씨 스텁을 깔지 않는다
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadUserWeightPort.loadWeightKg(new UserId(USER_ID))).willReturn(Optional.of(WEIGHT));
            given(loadRunningTrackPort.load(ROOM_ID, new UserId(USER_ID))).willReturn(jitteredTrack());

            // when
            GoalCheck check = finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then -> 남은 거리는 약 4,757m를 뺀 값이다. 다음 배치가 다시 확인해야 하므로 트랙도 지우지 않는다
            assertThat(check.finished()).isFalse();
            assertThat(check.remainingMeters()).isBetween(240, 250);
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
            verifyNoInteractions(createRunningRecordPort, updateRunningPlayerPort,
                    deleteRunningTrackPort, saveGpsTrackPort, updateRunningRoomPort);
        }

        @Test
        @DisplayName("같은 트랙도 조기 종료를 고른 종료(forced=true)는 확정 거리로 바로 판정한다")
        void userFinishConfirmsSameTrackImmediately() {
            // given -> 자동 종료나 forced=false였다면 미뤘을 트랙이다
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(jitteredTrack());

            // when
            finish();

            // then -> 목표의 95%라 제재 없는 조기 종료다
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
            assertThat(savedRecord().getTotalDistance().meters()).isLessThan(TARGET);
        }

        @Test
        @DisplayName("다 뛰었다고 보고 누른 종료(forced=false)도 확정 거리가 모자라면 미루고 남은 거리를 답한다")
        void deferredUserFinishLeavesEverything() {
            // given -> 화면 거리(흔들림 포함)로는 5km를 넘었다
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadUserWeightPort.loadWeightKg(new UserId(USER_ID))).willReturn(Optional.of(WEIGHT));
            given(loadRunningTrackPort.load(ROOM_ID, new UserId(USER_ID))).willReturn(jitteredTrack());

            // when
            GoalCheck check = finisher.finish(ROOM_ID, USER_ID, false);

            // then -> 그대로 확정하면 다 뛰었다고 믿는 사용자의 러닝이 조기 종료로 남는다
            assertThat(check.finished()).isFalse();
            assertThat(check.remainingMeters()).isBetween(240, 250);
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
            verifyNoInteractions(createRunningRecordPort, updateRunningPlayerPort,
                    deleteRunningTrackPort, saveGpsTrackPort, updateRunningRoomPort);
        }

        @Test
        @DisplayName("다 뛰었다고 보고 누른 종료(forced=false)가 확정 거리도 채웠으면 완주다")
        void userFinishCompletesWhenConfirmedDistanceReachesTarget() {
            // given -> 약 5,040m
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            GoalCheck check = finisher.finish(ROOM_ID, USER_ID, false);

            // then
            assertThat(check.finished()).isTrue();
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        }

        @Test
        @DisplayName("목표 없는 솔로 방은 forced=false여도 미루지 않고 끝낸다")
        void soloUserFinishNeverDefers() {
            // given -> 목표가 없으니 모자랄 거리도 없다
            RunningPlayer player = player(RunningPlayerStatus.RUNNING, null);
            givenPlayer(player);
            givenRoom(room(RunningRoomType.SOLO, null));
            givenTrack(track(400, 2.8));

            // when
            GoalCheck check = finisher.finish(ROOM_ID, USER_ID, false);

            // then
            assertThat(check.finished()).isTrue();
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        }

        @Test
        @DisplayName("이미 끝난 참가자면 끝냈다고 답해 RUNNING_FINISHED를 다시 보내게 한다")
        void answersFinishedForAlreadyFinishedPlayer() {
            // given
            givenPlayer(player(RunningPlayerStatus.COMPLETED, PAST.plusMinutes(20)));

            // when
            GoalCheck check = finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then -> 클라가 로컬 트랙을 지울 수 있게 버퍼도 비운다
            assertThat(check.finished()).isTrue();
            verify(deleteRunningTrackPort).delete(ROOM_ID, new UserId(USER_ID));
            verifyNoInteractions(updateRunningPlayerPort);
        }

        @Test
        @DisplayName("확정하면 필터 결과를 기록하고, 사용자 종료는 자동 종료 판정을 세지 않는다")
        void recordsFilterOnUserFinish() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then
            verify(recordRunningMetricPort).trackFiltered(any());
            verify(recordRunningMetricPort, never()).autoFinishChecked(anyBoolean());
            verify(recordRunningMetricPort, never()).userFinishDeferred(anyInt());
        }

        @Test
        @DisplayName("자동 종료가 확정되면 확정으로 세고 필터 결과를 기록한다")
        void recordsFinishedAutoFinish() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then
            verify(recordRunningMetricPort).autoFinishChecked(true);
            verify(recordRunningMetricPort).trackFiltered(any());
        }

        @Test
        @DisplayName("자동 종료가 미뤄지면 미룸으로만 센다 — 다시 시도할 때마다 필터 결과를 쌓지 않는다")
        void recordsPendingAutoFinishOnly() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadUserWeightPort.loadWeightKg(new UserId(USER_ID))).willReturn(Optional.of(WEIGHT));
            given(loadRunningTrackPort.load(ROOM_ID, new UserId(USER_ID))).willReturn(jitteredTrack());

            // when
            finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then
            verify(recordRunningMetricPort).autoFinishChecked(false);
            verify(recordRunningMetricPort, never()).trackFiltered(any());
        }

        @Test
        @DisplayName("다 뛰었다고 보고 누른 종료가 미뤄지면 남은 거리를 기록한다")
        void recordsDeferredUserFinish() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadUserWeightPort.loadWeightKg(new UserId(USER_ID))).willReturn(Optional.of(WEIGHT));
            given(loadRunningTrackPort.load(ROOM_ID, new UserId(USER_ID))).willReturn(jitteredTrack());

            // when
            GoalCheck check = finisher.finish(ROOM_ID, USER_ID, false);

            // then
            verify(recordRunningMetricPort).userFinishDeferred(check.remainingMeters());
            verify(recordRunningMetricPort, never()).autoFinishChecked(anyBoolean());
            verify(recordRunningMetricPort, never()).trackFiltered(any());
        }

        @Test
        @DisplayName("좌표 없이 누른 종료(forced=false)가 미뤄져도 로그에는 사용자 종료로 남긴다")
        void deferredEmptyUserFinishLogsFinishTrigger() {
            // given -> 시작 직후 위치 배치 전이라 트랙이 비었다. 마지막 좌표 경과 시간도 잴 수 없어
            // 자동 종료처럼 비어 있다 — 그 값으로 경로를 짐작하면 GOAL로 찍힌다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(new RunningTrack("[]", List.of()));
            LogCapture log = LogCapture.of(RunningFinishSteps.class);

            try {
                // when
                GoalCheck check = finisher.finish(ROOM_ID, USER_ID, false);

                // then
                assertThat(check.remainingMeters()).isEqualTo(TARGET);
                assertThat(log.messages(Level.INFO))
                        .filteredOn(message -> message.contains("종료 건너뜀"))
                        .singleElement(STRING)
                        .contains("trigger=FINISH", "lastPointLagSec=null");
            } finally {
                log.stop();
            }
        }

        @Test
        @DisplayName("종료를 미룰 때 일시정지 경계 수와 뺀 거리를 함께 남긴다")
        void deferredFinishLogsPauseBoundary() {
            // given -> 2.8m/s로 600초, 일시정지한 채 30초 동안 100m 옮겨 재개, 다시 600초 — 목표에 못 미친다.
            // 화면은 클라 로컬 거리로 목표에 닿았는데 서버가 미루면, 원인이 일시정지인지 로그로 가른다
            List<TrackPoint> points = new ArrayList<>();
            for (int i = 0; i <= 600; i++) {
                points.add(new TrackPoint(points.size(), 37.5 + i * 2.8 / METERS_PER_DEGREE, 127.0,
                        null, 5.0, null, null, CADENCE, null, TRACK_START.plusSeconds(i), 0));
            }
            double resumeNorth = 600 * 2.8 + 100.0;
            for (int i = 0; i <= 600; i++) {
                points.add(new TrackPoint(points.size(), 37.5 + (resumeNorth + i * 2.8) / METERS_PER_DEGREE, 127.0,
                        null, 5.0, null, null, CADENCE, null, TRACK_START.plusSeconds(630 + i), 1));
            }
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadUserWeightPort.loadWeightKg(new UserId(USER_ID))).willReturn(Optional.of(WEIGHT));
            given(loadRunningTrackPort.load(ROOM_ID, new UserId(USER_ID)))
                    .willReturn(new RunningTrack("raw", points));
            LogCapture log = LogCapture.of(RunningFinishSteps.class);

            try {
                // when
                GoalCheck check = finisher.finish(ROOM_ID, USER_ID, false);

                // then
                assertThat(check.remainingMeters()).isPositive();
                assertThat(log.messages(Level.INFO))
                        .filteredOn(message -> message.contains("종료 건너뜀"))
                        .singleElement(STRING)
                        .contains("pauseBoundaryCount=1", "pauseRemovedDistanceM=100");
            } finally {
                log.stop();
            }
        }

        @Test
        @DisplayName("이미 끝난 참가자의 재전송은 아무것도 세지 않는다")
        void recordsNothingForAlreadyFinishedPlayer() {
            // given
            givenPlayer(player(RunningPlayerStatus.COMPLETED, PAST.plusMinutes(20)));

            // when
            finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then -> 늦은 배치가 올 때마다 세면 확정 수가 부풀려진다
            verifyNoInteractions(recordRunningMetricPort);
        }
    }

    @Nested
    @DisplayName("끝내기 임대·단계 분리 테스트 (D-82)")
    class LeaseTest {

        private static final UserId USER = new UserId(USER_ID);

        private void givenLeaseHeld() {
            given(finishLeasePort.tryAcquire(ROOM_ID, USER)).willReturn(Optional.empty());
        }

        @Test
        @DisplayName("임대가 있으면 사용자 종료는 잠그지 않고 처리 중 예외로 돌려보낸다")
        void rejectsUserFinishWhileHeld() {
            // given -> 다시 붙기 전 소켓이 같은 러닝을 끝내는 중이다
            givenLeaseHeld();

            // when & then -> RUNNING_TRACK_UNAVAILABLE로 나가 앱이 '다시 길게 눌러주세요'로 안내한다(사용자가 다시 누른다)
            assertThatThrownBy(() -> finisher.finish(ROOM_ID, USER_ID, false))
                    .isInstanceOf(RunningFinishInProgressException.class);
            // 기다리지도 잠그지도 않는다 — 앞 요청이 쥔 임대를 잠금을 쥔 채 기다리면 교착이다
            verifyNoInteractions(lockRunningPlayerPort, lockRunningRoomPort, loadRunningTrackPort);
            verify(recordRunningMetricPort).finishInProgress(false);
            verify(finishLeasePort, never()).release(anyLong(), any(), any());
        }

        @Test
        @DisplayName("임대를 잡다 Redis가 끊기면 트랙 저장소 장애로 돌려보내고, 잠그지도 놓지도 않는다")
        void propagatesTrackUnavailableWhenLeaseStoreFails() {
            // given - 끝내기의 첫 Redis 호출이 실패한다. 어댑터가 트랙 읽기와 같은 예외로 바꿔 던진다
            given(finishLeasePort.tryAcquire(ROOM_ID, USER)).willThrow(new RunningTrackUnavailableException());

            // when & then - RUNNING_TRACK_UNAVAILABLE로 나가 앱이 저장소 문제로 안내하고 사용자가 다시 누른다(탈퇴는 503)
            assertThatThrownBy(() -> finisher.finish(ROOM_ID, USER_ID, true))
                    .isInstanceOf(RunningTrackUnavailableException.class);
            verifyNoInteractions(lockRunningPlayerPort, saveGpsTrackPort, loadWeatherPort);
            // 잡은 토큰이 없으니 놓을 것도 없다
            verify(finishLeasePort, never()).release(anyLong(), any(), any());
        }

        @Test
        @DisplayName("임대가 있으면 자동 종료는 알리지 않고 끝내지 않은 것으로 답한다")
        void skipsAutoFinishWhileHeld() {
            // given
            givenLeaseHeld();

            // when -> 이 경로에 ERROR를 보내면 클라가 로컬 트랙 전체를 다시 보낸다
            GoalCheck result = finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then -> 다음 배치가 다시 판정한다
            assertThat(result.finished()).isFalse();
            verifyNoInteractions(lockRunningPlayerPort, saveGpsTrackPort, loadWeatherPort);
            verify(recordRunningMetricPort).finishInProgress(true);
        }

        @Test
        @DisplayName("확정을 저장한 뒤에 자기 토큰으로 임대를 놓는다")
        void releasesOwnLeaseAfterConfirm() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 확정 전에 놓으면 그 사이 들어온 종료가 봉인을 다시 한다
            InOrder inOrder = inOrder(finishLeasePort, saveGpsTrackPort, createRunningRecordPort,
                    updateRunningPlayerPort);
            inOrder.verify(finishLeasePort).tryAcquire(ROOM_ID, USER);
            inOrder.verify(saveGpsTrackPort).save(any());
            inOrder.verify(createRunningRecordPort).create(any());
            inOrder.verify(updateRunningPlayerPort).update(any());
            inOrder.verify(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);
        }

        @Test
        @DisplayName("S3 원본 업로드는 판정과 확정의 잠금 사이, 잠금 밖에서 한다")
        void uploadsBetweenJudgeAndConfirmLocks() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 판정과 확정이 각자 잠그고, 업로드·날씨는 그 사이다(run 14 원인 제거)
            InOrder inOrder = inOrder(lockRunningPlayerPort, saveGpsTrackPort, loadWeatherPort,
                    createRunningRecordPort);
            inOrder.verify(lockRunningPlayerPort).lockInRoom(new RunningRoomId(ROOM_ID), USER);
            inOrder.verify(saveGpsTrackPort).save(any());
            inOrder.verify(loadWeatherPort).load(anyDouble(), anyDouble(), any());
            inOrder.verify(lockRunningPlayerPort).lockInRoom(new RunningRoomId(ROOM_ID), USER);
            inOrder.verify(createRunningRecordPort).create(any());
            // 판정 트랙 한 번만 읽는다 — 확정이 다시 읽으면 올린 원본과 기록이 다른 트랙에서 나온다
            verify(loadRunningTrackPort, times(1)).load(ROOM_ID, USER);
        }

        @Test
        @DisplayName("판정과 확정 사이에 다른 종료가 먼저 끝냈으면 기록을 저장하지 않는다")
        void skipsSaveWhenFinishedInBetween() {
            // given -> 판정 때는 RUNNING, 확정 때는 강제 종료 등이 먼저 확정해 둔 상태
            given(lockRunningPlayerPort.lockInRoom(new RunningRoomId(ROOM_ID), USER))
                    .willReturn(Optional.of(player(RunningPlayerStatus.RUNNING, null)),
                            Optional.of(player(RunningPlayerStatus.COMPLETED, PAST.plusMinutes(20))));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            GoalCheck result = finisher.finish(ROOM_ID, USER_ID, true);

            // then -> 이미 끝났으니 ack만 다시 — 기록이 두 번 남지 않는다
            assertThat(result.finished()).isTrue();
            verify(createRunningRecordPort, never()).create(any());
            verify(updateRunningPlayerPort, never()).update(any());
            verify(deleteRunningTrackPort).delete(ROOM_ID, USER);
            verify(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);
        }

        @Test
        @DisplayName("목표 미달로 미루면 S3·날씨를 부르지 않고 임대를 놓는다")
        void releasesWithoutSealWhenPending() {
            // given -> 2,800m — 목표 5,000m에 못 미친다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadUserWeightPort.loadWeightKg(USER)).willReturn(Optional.of(WEIGHT));
            given(loadRunningTrackPort.load(ROOM_ID, USER)).willReturn(track(1_001, 2.8));

            // when
            GoalCheck result = finisher.finish(ROOM_ID, USER_ID, false);

            // then -> 목표 근처 배치마다 헛업로드가 나지 않는다
            assertThat(result.finished()).isFalse();
            verifyNoInteractions(saveGpsTrackPort, loadWeatherPort, createRunningRecordPort);
            verify(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);
        }

        @Test
        @DisplayName("기록을 만들 수 없는 짧은 러닝은 S3·날씨 없이 상태만 확정한다")
        void confirmsStatusWithoutSealForShortRun() {
            // given -> 30초 · 81m — 최소 거리·시간 미만이다
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadUserWeightPort.loadWeightKg(USER)).willReturn(Optional.of(WEIGHT));
            given(loadRunningTrackPort.load(ROOM_ID, USER)).willReturn(track(30, 2.8));

            // when
            finish();

            // then -> 주인 없는 원본 객체를 남기지 않는다
            verifyNoInteractions(saveGpsTrackPort, loadWeatherPort, createRunningRecordPort);
            verify(updateRunningPlayerPort).update(any());
        }

        @Test
        @DisplayName("판정이 실패해도 임대를 놓는다")
        void releasesWhenJudgeFails() {
            // given -> 이 방의 참가자가 아니다
            givenPlayer(null);

            // when & then -> 안 놓으면 TTL까지 이 러너의 끝내기가 막힌다
            assertThatThrownBy(RunningFinisherTest.this::finish).isInstanceOf(NotRoomPlayerException.class);
            verify(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);
        }

        @Test
        @DisplayName("S3 업로드가 실패하면 저장하지 않고 임대를 놓는다")
        void releasesWhenSealFails() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadUserWeightPort.loadWeightKg(USER)).willReturn(Optional.of(WEIGHT));
            given(loadRunningTrackPort.load(ROOM_ID, USER)).willReturn(track(1_801, 2.8));
            willThrow(new IllegalStateException("S3 down")).given(saveGpsTrackPort).save(any());

            // when & then -> 확정되지 않았으니 다음 시도가 처음부터 다시 한다
            assertThatThrownBy(RunningFinisherTest.this::finish).isInstanceOf(IllegalStateException.class);
            verifyNoInteractions(createRunningRecordPort, updateRunningPlayerPort, deleteRunningTrackPort);
            verify(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);
        }

        @Test
        @DisplayName("임대 해제가 실패해도 이미 확정한 종료는 성공으로 답한다")
        void keepsConfirmedFinishWhenReleaseFails() {
            // given
            givenPlayer(player(RunningPlayerStatus.RUNNING, null));
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));
            willThrow(new IllegalStateException("redis down"))
                    .given(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);

            // when -> 실패로 답하면 기록은 남았는데 클라는 로컬 트랙을 붙든 채 재전송한다
            GoalCheck result = finisher.finish(ROOM_ID, USER_ID, true);

            // then -> 임대는 TTL이 지나면 풀린다
            assertThat(result.finished()).isTrue();
            verify(createRunningRecordPort).create(any());
        }
    }
}
