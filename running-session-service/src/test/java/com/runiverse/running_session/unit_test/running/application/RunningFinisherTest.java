package com.runiverse.running_session.unit_test.running.application;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.running.command.forcefinish.RunningForceFinishRequestedEvent;
import com.runiverse.running_session.application.running.common.CalorieCalculator;
import com.runiverse.running_session.application.running.common.GoalCheck;
import com.runiverse.running_session.application.running.common.LiveRunningStatusChanger;
import com.runiverse.running_session.application.running.common.RunningComboArchiver;
import com.runiverse.running_session.application.running.common.RunningFinishProperties;
import com.runiverse.running_session.application.running.common.RunningFinishSteps;
import com.runiverse.running_session.application.running.common.RunningFinisher;
import com.runiverse.running_session.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_session.application.running.exception.RunningFinishInProgressException;
import com.runiverse.running_session.application.running.exception.RunningNotStartableException;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.exception.RunningTrackUnavailableException;
import com.runiverse.running_session.application.running.port.out.CreateRunningRecordPort;
import com.runiverse.running_session.application.running.port.out.CreatedRunningRecord;
import com.runiverse.running_session.application.running.port.out.DeleteRunningTrackPort;
import com.runiverse.running_session.application.running.port.out.ExistsRunningRecordPort;
import com.runiverse.running_session.application.running.port.out.FinishLeasePort;
import com.runiverse.running_session.application.running.port.out.FinishRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.GpsTrackUpload;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.LoadRunningTrackPort;
import com.runiverse.running_session.application.running.port.out.LoadWeatherPort;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.MarkRunningComboFinishedPort;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishAccountCleanupCompletedPort;
import com.runiverse.running_session.application.running.port.out.PublishParticipantResultPort;
import com.runiverse.running_session.application.running.port.out.RecordRunningMetricPort;
import com.runiverse.running_session.application.running.port.out.RunningTrack;
import com.runiverse.running_session.application.running.port.out.SaveGpsTrackPort;
import com.runiverse.running_session.application.running.port.out.TrackPoint;
import com.runiverse.running_session.application.running.port.out.Weather;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.record.RunningRecord;
import com.runiverse.running_session.domain.running.record.RunningSplit;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.support.LogCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.runiverse.running_session.support.TrackFilterFixtures.DEFAULT_PROPERTIES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

// 메인 RunningFinisherTest를 옮겼다 — 세션은 방 잠금 하나로 줄을 세우고, 몸무게는 참가 행에서 읽고,
// 쿨다운은 포트 대신 참가자의 cooldownUntil로 남긴다. 콤보 · 평균 페이스 · 강제 종료 요청은 뒤 단계라 여기서 보지 않는다
@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 종료 단위 테스트")
public class RunningFinisherTest {

    private static final UUID USER_ID = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UUID OTHER_USER_ID = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f36");
    private static final long PLAYER_ID = 42L;
    private static final long OTHER_PLAYER_ID = 43L;
    private static final long ROOM_ID = 125L;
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

    // 조기 종료 제재 기간 — 방 확정이 실어 온 방의 값이다. 취소 이탈(leaveCooldownSeconds)과 따로 둔다
    private static final int EARLY_FINISH_COOLDOWN_SECONDS = 1_200;
    private static final int LEAVE_COOLDOWN_SECONDS = 600;
    // 운영 설정 그대로 — 페널티 경계는 목표의 80%다
    private static final RunningFinishProperties PROPERTIES = new RunningFinishProperties(
            0.8, 10, 100, 60, 3.0);
    // 저장이 매긴 번호 — 결과 이벤트가 그대로 싣는다
    private static final CreatedRunningRecord CREATED = new CreatedRunningRecord(1_000_001L, Map.of(1, 1_000_003L));

    @Mock
    private LockRunningRoomPort lockRunningRoomPort;

    @Mock
    private LoadRunningTrackPort loadRunningTrackPort;

    @Mock
    private LoadWeatherPort loadWeatherPort;

    @Mock
    private SaveGpsTrackPort saveGpsTrackPort;

    @Mock
    private CreateRunningRecordPort createRunningRecordPort;

    @Mock
    private FinishRunningPlayerPort finishRunningPlayerPort;

    // 본문 · 크기 검사는 어댑터 테스트가 본다 — 여기서는 언제 무엇을 넘기는지만 본다
    @Mock
    private PublishParticipantResultPort publishParticipantResultPort;

    @Mock
    private PublishAccountCleanupCompletedPort publishAccountCleanupCompletedPort;

    // 콤보 저장은 RunningComboArchiverTest가 본다 — 여기서는 방을 닫을 때 어느 쪽을 거는지만 본다
    @Mock
    private RunningComboArchiver runningComboArchiver;

    @Mock
    private MarkRunningComboFinishedPort markRunningComboFinishedPort;

    @Mock
    private DeleteRunningTrackPort deleteRunningTrackPort;

    @Mock
    private ExistsRunningRecordPort existsRunningRecordPort;

    // 판정·발행·실패 처리는 LiveRunningStatusChangerTest가 본다 — 여기서는 언제 부르는지만 본다
    @Mock
    private LiveRunningStatusChanger liveRunningStatusChanger;

    // 메트릭 이름·태그는 구현체 테스트가 본다 — 여기서는 언제 무엇을 알리는지만 본다
    @Mock
    private RecordRunningMetricPort recordRunningMetricPort;

    // 임대 자체는 어댑터 테스트가 본다 — 여기서는 기본으로 잡히게 두고, 겹침은 따로 본다
    @Mock
    private FinishLeasePort finishLeasePort;

    @Mock
    private ApplicationEventPublisher eventPublisher;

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
                        loadRunningTrackPort, // LoadRunningTrackPort
                        createRunningRecordPort, // CreateRunningRecordPort
                        existsRunningRecordPort, // ExistsRunningRecordPort
                        finishRunningPlayerPort, // FinishRunningPlayerPort
                        publishParticipantResultPort, // PublishParticipantResultPort
                        publishAccountCleanupCompletedPort, // PublishAccountCleanupCompletedPort
                        runningComboArchiver, // RunningComboArchiver
                        markRunningComboFinishedPort, // MarkRunningComboFinishedPort
                        deleteRunningTrackPort, // DeleteRunningTrackPort
                        liveRunningStatusChanger, // LiveRunningStatusChanger
                        PROPERTIES, // RunningFinishProperties
                        DEFAULT_PROPERTIES, // TrackFilterProperties
                        recordRunningMetricPort, // RecordRunningMetricPort
                        eventPublisher), // ApplicationEventPublisher
                saveGpsTrackPort, // SaveGpsTrackPort
                loadWeatherPort, // LoadWeatherPort
                PROPERTIES, // RunningFinishProperties
                recordRunningMetricPort);
        // 이 클래스의 트랙은 대부분 유효 러닝을 통과해 기록이 남는다 —
        // 기록 없이 닫히는 경우만 개별 테스트가 뒤집는다
        lenient().when(existsRunningRecordPort.existsInRoom(new RunningRoomId(ROOM_ID)))
                .thenReturn(true);
        lenient().when(finishLeasePort.tryAcquire(anyLong(), any())).thenReturn(Optional.of(LEASE_TOKEN));
        lenient().when(createRunningRecordPort.create(any())).thenReturn(CREATED);
    }

    // 진행 중인 참가 행 — 몸무게 · 프로필 사본은 진행 중일 때만 있다(D-97)
    private static PlayerDraft active(long playerId, UUID userId, RunningPlayerStatus status) {
        return new PlayerDraft(playerId, userId, status, "완두콩", null, WEIGHT, null, null, null);
    }

    private static PlayerDraft running() {
        return active(PLAYER_ID, USER_ID, RunningPlayerStatus.RUNNING);
    }

    // 종료 시각이 찍힌 참가자 = 이미 확정이 끝난 참가자다(deleted_at이 곧 종료 표시)
    private static PlayerDraft finished(RunningPlayerStatus status, RunningPlayerEndReason endReason,
                                        LocalDateTime deletedAt) {
        return new PlayerDraft(PLAYER_ID, USER_ID, status, null, null, null, endReason, null, deletedAt);
    }

    private static RunningRoom room(RunningRoomType type, Integer targetDistance) {
        return room(type, targetDistance, type == RunningRoomType.SOLO ? 1 : 2, running());
    }

    private static RunningRoom room(RunningRoomType type, Integer targetDistance, int currentPlayerCount,
                                    PlayerDraft... players) {
        boolean solo = type == RunningRoomType.SOLO;
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(type)
                .status(RunningRoomStatus.STARTED)
                .startAt(PAST)
                // 솔로는 모집 · 강제 종료가 없다
                .matchingClosedAt(solo ? null : PAST.minusMinutes(10))
                .forceFinishAt(solo ? null : PAST.plusHours(6))
                .targetDistance(targetDistance)
                .currentPlayerCount(currentPlayerCount)
                .maxPlayerCount(solo ? 1 : 4)
                .leaveCooldownSeconds(LEAVE_COOLDOWN_SECONDS)
                .earlyFinishCooldownSeconds(EARLY_FINISH_COOLDOWN_SECONDS)
                .players(List.of(players))
                .build();
    }

    private static RoomPlayer me(RunningRoom room) {
        return room.playerOf(new UserId(USER_ID)).orElseThrow();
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

    private void givenRoom(RunningRoom room) {
        given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room));
    }

    private void givenTrack(RunningTrack track) {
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

    @Nested
    @DisplayName("멱등 테스트")
    class IdempotencyTest {

        @Test
        @DisplayName("이미 완주 확정된 참가자는 다시 확정하지 않고 넘어간다")
        void skipsAlreadyCompletedPlayer() {
            // given -> 앞선 요청이나 타임아웃이 먼저 확정해 둔 상태
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, finished(RunningPlayerStatus.COMPLETED,
                    RunningPlayerEndReason.COMPLETED, PAST.plusMinutes(20))));

            // when & then -> 도메인 상태 전이를 다시 시도하면 500이 된다
            assertThatCode(RunningFinisherTest.this::finish).doesNotThrowAnyException();
            verifyNoInteractions(finishRunningPlayerPort);
        }

        @Test
        @DisplayName("이미 이탈 확정된 참가자도 같은 경로를 탄다")
        void skipsAlreadyLeftPlayer() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, finished(RunningPlayerStatus.RUNNING_LEFT_PENALTY,
                    RunningPlayerEndReason.EARLY_FINISH, PAST.plusMinutes(10))));

            // when & then
            assertThatCode(RunningFinisherTest.this::finish).doesNotThrowAnyException();
            verifyNoInteractions(finishRunningPlayerPort);
        }

        @Test
        @DisplayName("확정을 건너뛰어도 로컬 트랙 정리를 위해 버퍼는 비운다")
        void deletesTrackOnRepeatedFinish() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, finished(RunningPlayerStatus.COMPLETED,
                    RunningPlayerEndReason.COMPLETED, PAST.plusMinutes(20))));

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
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
            assertThat(me(room).getDeletedAt()).isPresent();
        }

        @Test
        @DisplayName("목표의 80%를 채운 조기 종료는 페널티가 없다")
        void leavesWithoutPenaltyAtRatioBoundary() {
            // given -> 4,002.5m를 뛰어 구간 경계가 정확히 4,000m에서 끊긴다 = 목표의 80%
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_602, 2.5));

            // when
            finish();

            // then -> 경계값은 페널티가 아니다(비율 미만일 때만 제재)
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
        }

        @Test
        @DisplayName("목표의 80%에 못 미치면 페널티가 붙는다")
        void leavesWithPenaltyBelowRatio() {
            // given -> 3,992.5m를 뛰어 3,990m에서 끊긴다 = 79.8%로 경계 바로 아래
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_598, 2.5));

            // when
            finish();

            // then
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_PENALTY);
        }

        @Test
        @DisplayName("제재 대상이면 끝난 시각에 방의 조기 종료 쿨다운을 더한 시각까지 막는다")
        void setsCooldownUntilOnPenalty() {
            // given -> 3,990m = 79.8%로 경계 바로 아래. 동료가 있는 방이다
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_598, 2.5));

            // when
            finish();

            // then -> 쿨다운은 절대 시각으로 참가자에 남는다 — 결과를 다시 보내도 같은 값이다(D-103).
            //         기간은 취소 이탈과 따로, 방 확정이 실어 온 값이다
            RoomPlayer player = me(room);
            assertThat(player.getCooldownUntil()).contains(
                    player.getDeletedAt().orElseThrow().plusSeconds(EARLY_FINISH_COOLDOWN_SECONDS));
        }

        @Test
        @DisplayName("1인 확정 방에서는 비율이 미달이어도 제재하지 않는다")
        void exemptsSoleRunnerFromPenalty() {
            // given -> 아무도 안 붙어 혼자 확정된 방이다. 곤란해지는 상대가 없다
            RunningRoom room = room(RunningRoomType.MATCH, TARGET, 1, running());
            givenRoom(room);
            givenTrack(track(1_598, 2.5));

            // when
            finish();

            // then
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
            assertThat(me(room).getCooldownUntil()).isEmpty();
        }

        @Test
        @DisplayName("초대 방에서는 동료가 있고 비율이 미달이어도 제재하지 않는다")
        void exemptsInviteRoomFromPenalty() {
            // given -> 매칭 방이면 제재되는 조건(2인 이상·79.8%)을 그대로 두고 방 종류만 바꾼다.
            //          제재는 모르는 사람끼리 모이는 매칭의 약속 장치라 친구끼리인 초대 방에는 없다
            RunningRoom room = room(RunningRoomType.INVITE, TARGET);
            givenRoom(room);
            givenTrack(track(1_598, 2.5));

            // when
            finish();

            // then
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
            assertThat(me(room).getCooldownUntil()).isEmpty();
        }

        @Test
        @DisplayName("완주하면 쿨다운을 걸지 않는다")
        void doesNotSetCooldownOnComplete() {
            // given -> 목표를 채운 러닝
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(2_001, 2.5));

            // when
            finish();

            // then
            assertThat(me(room).getCooldownUntil()).isEmpty();
        }

        @Test
        @DisplayName("기록을 만들 수 없는 트랙이면 실제 거리를 0으로 판정한다")
        void treatsUnusableTrackAsZeroDistance() {
            // given -> 좌표가 하나도 안 올라온 러닝
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(new RunningTrack("", List.of()));

            // when -> 상태는 확정한다. 기록만 남기지 않는다
            finish();

            // then
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_PENALTY);
        }

        @Test
        @DisplayName("목표가 없는 솔로 러닝은 사용자가 끝내면 완주다")
        void completesSoloWithoutTarget() {
            // given -> 솔로 방은 target_distance가 null이라 비율을 잴 분모가 없다
            RunningRoom room = room(RunningRoomType.SOLO, null);
            givenRoom(room);
            givenTrack(track(1_601, 2.5));

            // when
            finish();

            // then
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        }

        @Test
        @DisplayName("확정한 참가자는 방과 함께 저장하고 트랙 버퍼를 비운다")
        void writesBackPlayerAndClearsTrack() {
            // given
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 이 호출이 빠지면 상태 전이가 통째로 사라진다
            verify(finishRunningPlayerPort).finish(room, me(room));
            verify(deleteRunningTrackPort).delete(ROOM_ID, new UserId(USER_ID));
        }
    }

    @Nested
    @DisplayName("끝난 이유 테스트")
    class EndReasonTest {

        @Test
        @DisplayName("사용자가 끝낸 종료가 목표에 닿았으면 끝난 이유는 COMPLETED다")
        void completedOnUserFinish() {
            // given -> 약 5,040m
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_801, 2.8));

            // when
            finisher.finish(ROOM_ID, USER_ID, false);

            // then
            assertThat(me(room).getEndReason()).contains(RunningPlayerEndReason.COMPLETED);
        }

        @Test
        @DisplayName("목표 도달 자동 종료로 끝나면 끝난 이유는 GOAL_REACHED다")
        void goalReachedOnAutoFinish() {
            // given
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_801, 2.8));

            // when
            finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then -> 최종 상태는 같은 COMPLETED이고 어느 길로 끝났는지만 다르다
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
            assertThat(me(room).getEndReason()).contains(RunningPlayerEndReason.GOAL_REACHED);
        }

        @Test
        @DisplayName("목표에 못 미친 조기 종료는 제재가 없어도 끝난 이유가 EARLY_FINISH다")
        void earlyFinishBelowTarget() {
            // given -> 4,000m = 목표의 80%라 제재는 없다
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_602, 2.5));

            // when
            finish();

            // then
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
            assertThat(me(room).getEndReason()).contains(RunningPlayerEndReason.EARLY_FINISH);
        }

        @Test
        @DisplayName("목표 없는 솔로를 사용자가 끝내면 끝난 이유는 COMPLETED다")
        void completedOnSoloFinish() {
            // given
            RunningRoom room = room(RunningRoomType.SOLO, null);
            givenRoom(room);
            givenTrack(track(400, 2.8));

            // when
            finish();

            // then -> 비율을 잴 기준이 없어 조기 종료가 될 수 없다
            assertThat(me(room).getEndReason()).contains(RunningPlayerEndReason.COMPLETED);
        }
    }

    @Nested
    @DisplayName("기록 저장 테스트")
    class RecordTest {

        // 각 케이스는 같은 러닝(목표를 넘겨 뛴 5,040m)에서 한 측면씩만 본다
        private RunningRecord finishAndCapture(RunningTrack track) {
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

            // then -> 구간 합은 구간마다 반올림돼 총합과 어긋난다. 몸무게는 참가 행의 값이다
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
            givenRoom(room);
            givenTrack(track(1_801, 2.8));
            finish();
            return room;
        }

        @Test
        @DisplayName("아직 뛰는 참가자가 있으면 방을 닫지 않는다")
        void keepsRoomOpenWhileOthersRun() {
            // given -> 2인 방에서 나만 먼저 끝냈다
            RunningRoom room = room(RunningRoomType.MATCH, TARGET, 2, running(),
                    active(OTHER_PLAYER_ID, OTHER_USER_ID, RunningPlayerStatus.RUNNING));

            // when
            finishIn(room);

            // then -> 방은 열려 있지만 내 확정은 저장돼야 한다. 닫지 않으니 기록 유무도 묻지 않는다
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
            assertThat(room.getCloseAt()).isEmpty();
            verify(finishRunningPlayerPort).finish(room, me(room));
            verify(existsRunningRecordPort, never()).existsInRoom(any());
        }

        @Test
        @DisplayName("전원이 종료되면 방이 닫힌다")
        void closesRoomWhenLastPlayerFinishes() {
            // given -> 방에 남은 러너가 나 하나다

            // when
            RunningRoom room = finishIn(room(RunningRoomType.MATCH, TARGET));

            // then -> 상태와 닫힌 시각이 함께 확정되고 참가자와 함께 저장된다
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
            assertThat(room.getCloseAt()).isPresent();
            verify(finishRunningPlayerPort).finish(room, me(room));
        }

        @Test
        @DisplayName("시작하지 않은 참가자(JOINED)만 남으면 방을 닫고 그 참가자는 그대로 둔다")
        void closesRoomLeavingJoinedPlayer() {
            // given -> 상대는 RUNNING_START를 보내지 않았다
            RunningRoom room = room(RunningRoomType.MATCH, TARGET, 2, running(),
                    active(OTHER_PLAYER_ID, OTHER_USER_ID, RunningPlayerStatus.JOINED));

            // when
            finishIn(room);

            // then -> 달리는 사람이 없으니 닫는다. 미출석자는 강제 종료 예약이 정리한다(예약 작업 단계)
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
            RoomPlayer other = room.playerOf(new UserId(OTHER_USER_ID)).orElseThrow();
            assertThat(other.getStatus()).isEqualTo(RunningPlayerStatus.JOINED);
            assertThat(other.isActive()).isTrue();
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
        }

        @Test
        @DisplayName("기록을 만든 뒤에 방의 기록 유무를 묻는다")
        void checksRecordsAfterCreatingRecord() {
            // when
            finishIn(room(RunningRoomType.MATCH, TARGET));

            // then -> 순서가 뒤집히면 혼자 뛴 방이 방금 남긴 기록을 못 보고 CANCELLED로 닫힌다
            InOrder order = inOrder(createRunningRecordPort, existsRunningRecordPort, finishRunningPlayerPort);
            order.verify(createRunningRecordPort).create(any());
            order.verify(existsRunningRecordPort).existsInRoom(new RunningRoomId(ROOM_ID));
            order.verify(finishRunningPlayerPort).finish(any(), any());
        }
    }

    @Nested
    @DisplayName("콤보 마무리 테스트")
    class ComboTest {

        // 상대가 아직 뛰는 2인 방
        private RunningRoom roomWithOtherRunner() {
            return room(RunningRoomType.MATCH, TARGET, 2, running(),
                    active(OTHER_PLAYER_ID, OTHER_USER_ID, RunningPlayerStatus.RUNNING));
        }

        @Test
        @DisplayName("방을 FINISHED로 닫으면 콤보 저장을 커밋 뒤로 건다")
        void archivesCombosWhenRoomFinishes() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 같은 트랜잭션에서 저장하면 콤보 실패가 이 종료까지 롤백시킨다
            verify(runningComboArchiver).archiveAfterCommit(ROOM_ID);
            verify(runningComboArchiver, never()).discardAfterCommit(anyLong());
            verifyNoInteractions(markRunningComboFinishedPort);
        }

        @Test
        @DisplayName("방을 닫을 때 한 번도 시작하지 않은 참가가 남았으면 노쇼 정리를 요청한다 — 강제 종료까지 두면 다음 러닝이 막힌다")
        void requestsNoShowCleanupWhenRoomClosesWithJoined() {
            // given -> 상대는 시작 메시지를 한 번도 보내지 않았다
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, running(),
                    active(OTHER_PLAYER_ID, OTHER_USER_ID, RunningPlayerStatus.JOINED)));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 커밋 뒤 리스너가 새 트랜잭션에서 정리한다
            verify(eventPublisher).publishEvent(new RunningForceFinishRequestedEvent(ROOM_ID));
        }

        @Test
        @DisplayName("남은 참가가 없으면 노쇼 정리를 요청하지 않는다")
        void skipsNoShowCleanupWithoutJoined() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("기록 없이 CANCELLED로 닫으면 콤보를 저장하지 않고 상태만 지운다")
        void discardsCombosWhenRoomCancels() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));
            given(existsRunningRecordPort.existsInRoom(new RunningRoomId(ROOM_ID))).willReturn(false);

            // when
            finish();

            // then -> 방 콤보 이벤트도 나가지 않는다(D-121)
            verify(runningComboArchiver).discardAfterCommit(ROOM_ID);
            verify(runningComboArchiver, never()).archiveAfterCommit(anyLong());
        }

        @Test
        @DisplayName("아직 뛰는 참가자가 있으면 방 콤보는 건드리지 않고, 커밋 뒤에 내 종료 표시를 남긴다")
        void marksComboFinishedAfterCommit() {
            // given -> 나만 먼저 끝냈다
            givenRoom(roomWithOtherRunner());
            givenTrack(track(1_801, 2.8));
            TransactionSynchronizationManager.initSynchronization();
            try {
                // when
                finish();

                // then -> 롤백될 종료로 콤보를 끊으면 되돌릴 길이 없다
                verifyNoInteractions(markRunningComboFinishedPort, runningComboArchiver);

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
        @DisplayName("종료 표시를 못 남겨도 던지지 않고 ERROR로 남긴다")
        void swallowsMarkFailure() {
            // given
            RunningRoom room = roomWithOtherRunner();
            givenRoom(room);
            givenTrack(track(1_801, 2.8));
            willThrow(new IllegalStateException("redis down"))
                    .given(markRunningComboFinishedPort).markFinished(ROOM_ID, new UserId(USER_ID));
            LogCapture log = LogCapture.of(RunningFinishSteps.class);

            try {
                // when -> 콤보는 곁가지다. 종료는 이미 확정됐다
                assertThatCode(RunningFinisherTest.this::finish).doesNotThrowAnyException();

                // then
                assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
                assertThat(log.messages(Level.ERROR)).containsExactly(
                        "[러닝] 종료 참가자 콤보 끊기 실패: 처리하지 못한 예외 - roomId=" + ROOM_ID
                                + ", userId=" + USER_ID);
            } finally {
                log.stop();
            }
        }

        @Test
        @DisplayName("이미 끝난 참가자가 다시 보내면 콤보를 건드리지 않는다")
        void skipsRepeatedFinish() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, finished(RunningPlayerStatus.COMPLETED,
                    RunningPlayerEndReason.COMPLETED, PAST.plusMinutes(20))));

            // when
            finish();

            // then
            verifyNoInteractions(markRunningComboFinishedPort, runningComboArchiver);
        }
    }

    @Nested
    @DisplayName("참가자 결과 발행 테스트 (14-3)")
    class ResultPublishTest {

        @Captor
        private ArgumentCaptor<ParticipantResult> resultCaptor;

        private ParticipantResult published() {
            verify(publishParticipantResultPort).publish(resultCaptor.capture());
            return resultCaptor.getValue();
        }

        @Test
        @DisplayName("기록을 남기면 끝난 참가자 · 방과 함께 저장한 기록 · 번호 · 확정 시각을 싣는다")
        void publishesResultWithRecord() {
            // given
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 확정 시각은 참가자 종료 시각과 같다(메인 사본의 created_at)
            ParticipantResult result = published();
            assertThat(result.room()).isSameAs(room);
            assertThat(result.player()).isSameAs(me(room));
            assertThat(result.player().getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
            assertThat(result.record()).hasValueSatisfying(finalized -> {
                assertThat(finalized.record()).isSameAs(savedRecord());
                assertThat(finalized.ids()).isEqualTo(CREATED);
                assertThat(finalized.finalizedAt()).isEqualTo(me(room).getDeletedAt().orElseThrow());
            });
        }

        @Test
        @DisplayName("기록 최소 기준에 못 미치면 기록 없이 상태만 싣는다")
        void publishesResultWithoutRecord() {
            // given -> 50m라 기록을 만들지 않는다 — 업로드 · 날씨도 타지 않는다
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadRunningTrackPort.load(ROOM_ID, new UserId(USER_ID))).willReturn(track(51, 1.0));

            // when
            finish();

            // then
            assertThat(published().record()).isEmpty();
            verify(createRunningRecordPort, never()).create(any());
        }

        @Test
        @DisplayName("마지막 러너면 닫힌 방을 싣는다 — 참가자 종료 · 방 닫기를 저장한 뒤에 쓴다")
        void publishesAfterClosingRoom() {
            // given
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then
            InOrder order = inOrder(finishRunningPlayerPort, publishParticipantResultPort);
            order.verify(finishRunningPlayerPort).finish(room, me(room));
            order.verify(publishParticipantResultPort).publish(any());
            assertThat(published().room().getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
        }

        @Test
        @DisplayName("이미 끝난 참가자가 다시 보내면 결과를 다시 쓰지 않는다 — 첫 확정의 결과가 이미 나갔다")
        void skipsRepeatedFinish() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, finished(RunningPlayerStatus.COMPLETED,
                    RunningPlayerEndReason.COMPLETED, PAST.plusMinutes(20))));

            // when
            finish();

            // then
            verifyNoInteractions(publishParticipantResultPort);
        }

        @Test
        @DisplayName("목표 미달로 미루면 결과를 쓰지 않는다")
        void skipsPendingFinish() {
            // given -> 약 1,400m
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadRunningTrackPort.load(ROOM_ID, new UserId(USER_ID))).willReturn(track(501, 2.8));

            // when
            finisher.finish(ROOM_ID, USER_ID, false);

            // then
            verifyNoInteractions(publishParticipantResultPort);
        }
    }

    @Nested
    @DisplayName("거부 테스트")
    class RejectTest {

        @Test
        @DisplayName("이 방의 참가자가 아니면 거부한다")
        void rejectNonRoomPlayer() {
            // given -> 남의 방 번호를 실어 보냈다
            givenRoom(room(RunningRoomType.MATCH, TARGET, 1,
                    active(OTHER_PLAYER_ID, OTHER_USER_ID, RunningPlayerStatus.RUNNING)));

            // when & then
            assertThatThrownBy(RunningFinisherTest.this::finish)
                    .isInstanceOf(NotRoomPlayerException.class);
            verifyNoInteractions(finishRunningPlayerPort, deleteRunningTrackPort);
        }

        @Test
        @DisplayName("RUNNING_START를 거치지 않은 참가자는 확정할 러닝이 없다")
        void rejectNotStartedPlayer() {
            // given -> 배정만 받고 시작 메시지는 보내지 않았다
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2,
                    active(PLAYER_ID, USER_ID, RunningPlayerStatus.JOINED)));

            // when & then -> 도메인 예외로 새면 500이라 여기서 거른다
            assertThatThrownBy(RunningFinisherTest.this::finish)
                    .isInstanceOf(RunningNotStartableException.class);
            verifyNoInteractions(finishRunningPlayerPort, deleteRunningTrackPort);
        }

        @Test
        @DisplayName("방 확정이 아직 닿지 않은 방이면 거부한다")
        void rejectUnknownRoom() {
            // given -> 목표 거리와 참가자를 정하는 쪽이 방이라 방 없이는 판정할 수 없다
            given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID)))
                    .willReturn(Optional.empty());

            // when & then -> RUNNING_SESSION_UNAVAILABLE로 나가 앱이 잠시 뒤 다시 보낸다(D-98)
            assertThatThrownBy(RunningFinisherTest.this::finish)
                    .isInstanceOf(RunningSessionUnavailableException.class);
            verifyNoInteractions(finishRunningPlayerPort, deleteRunningTrackPort);
        }
    }

    @Nested
    @DisplayName("화면 상태 테스트")
    class LiveStatusTest {

        @Test
        @DisplayName("확정하면 방의 목표 거리와 함께 FINISHED로 바꾼다")
        void marksFinished() {
            // given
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
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, finished(RunningPlayerStatus.COMPLETED,
                    RunningPlayerEndReason.COMPLETED, PAST.plusMinutes(20))));

            // when
            finish();

            // then
            verifyNoInteractions(liveRunningStatusChanger);
        }

        @Test
        @DisplayName("트랜잭션 동기화가 활성이면 커밋 뒤에 알린다")
        void marksFinishedOnlyAfterCommit() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));
            TransactionSynchronizationManager.initSynchronization();
            try {
                // when
                finish();

                // then -> 롤백될 종료를 FINISHED로 알리면 되돌릴 길이 없다. 트랙도 아직 지우지 않는다
                verifyNoInteractions(liveRunningStatusChanger, deleteRunningTrackPort);

                // when -> 커밋 성공을 흉내 낸다
                TransactionSynchronizationManager.getSynchronizations()
                        .forEach(TransactionSynchronization::afterCommit);

                // then
                verify(liveRunningStatusChanger).change(
                        ROOM_ID, new UserId(USER_ID), TARGET, LiveRunningStatus.FINISHED);
                verify(deleteRunningTrackPort).delete(ROOM_ID, new UserId(USER_ID));
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
        }

        @Test
        @DisplayName("롤백되면 FINISHED로 알리지 않는다")
        void skipsOnRollback() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));
            TransactionSynchronizationManager.initSynchronization();
            try {
                finish();

                // when -> 커밋 실패를 흉내 낸다
                TransactionSynchronizationManager.getSynchronizations().forEach(synchronization ->
                        synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

                // then -> 참가자는 여전히 RUNNING이다. 재시도가 같은 트랙으로 다시 확정한다
                verifyNoInteractions(liveRunningStatusChanger, deleteRunningTrackPort);
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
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

        // 미루는 경로는 기록을 만들지 않으므로 업로드·날씨 스텁을 깔지 않는다
        private void givenShortTrack(RunningTrack track) {
            given(loadRunningTrackPort.load(ROOM_ID, new UserId(USER_ID))).willReturn(track);
        }

        @Test
        @DisplayName("확정 거리도 목표 이상이면 완주로 확정하고 끝냈다고 답한다")
        void completesWhenConfirmedDistanceReachesTarget() {
            // given -> 약 5,040m
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_801, 2.8));

            // when
            GoalCheck check = finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then
            assertThat(check.finished()).isTrue();
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        }

        @Test
        @DisplayName("확정 거리가 목표에 못 미치면 아무것도 바꾸지 않고 남은 거리를 답한다")
        void leavesEverythingWhenConfirmedDistanceFallsShort() {
            // given
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenShortTrack(jitteredTrack());

            // when
            GoalCheck check = finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then -> 남은 거리는 약 4,757m를 뺀 값이다. 다음 배치가 다시 확인해야 하므로 트랙도 지우지 않는다
            assertThat(check.finished()).isFalse();
            assertThat(check.remainingMeters()).isBetween(240, 250);
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
            verifyNoInteractions(createRunningRecordPort, finishRunningPlayerPort,
                    deleteRunningTrackPort, saveGpsTrackPort);
        }

        @Test
        @DisplayName("같은 트랙도 조기 종료를 고른 종료(forced=true)는 확정 거리로 바로 판정한다")
        void userFinishConfirmsSameTrackImmediately() {
            // given -> 자동 종료나 forced=false였다면 미뤘을 트랙이다
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(jitteredTrack());

            // when
            finish();

            // then -> 목표의 95%라 제재 없는 조기 종료다
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
            assertThat(savedRecord().getTotalDistance().meters()).isLessThan(TARGET);
        }

        @Test
        @DisplayName("다 뛰었다고 보고 누른 종료(forced=false)도 확정 거리가 모자라면 미루고 남은 거리를 답한다")
        void deferredUserFinishLeavesEverything() {
            // given -> 화면 거리(흔들림 포함)로는 5km를 넘었다
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenShortTrack(jitteredTrack());

            // when
            GoalCheck check = finisher.finish(ROOM_ID, USER_ID, false);

            // then -> 그대로 확정하면 다 뛰었다고 믿는 사용자의 러닝이 조기 종료로 남는다
            assertThat(check.finished()).isFalse();
            assertThat(check.remainingMeters()).isBetween(240, 250);
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
            verifyNoInteractions(createRunningRecordPort, finishRunningPlayerPort,
                    deleteRunningTrackPort, saveGpsTrackPort);
        }

        @Test
        @DisplayName("다 뛰었다고 보고 누른 종료(forced=false)가 확정 거리도 채웠으면 완주다")
        void userFinishCompletesWhenConfirmedDistanceReachesTarget() {
            // given -> 약 5,040m
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_801, 2.8));

            // when
            GoalCheck check = finisher.finish(ROOM_ID, USER_ID, false);

            // then
            assertThat(check.finished()).isTrue();
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        }

        @Test
        @DisplayName("목표 없는 솔로 방은 forced=false여도 미루지 않고 끝낸다")
        void soloUserFinishNeverDefers() {
            // given -> 목표가 없으니 모자랄 거리도 없다
            RunningRoom room = room(RunningRoomType.SOLO, null);
            givenRoom(room);
            givenTrack(track(400, 2.8));

            // when
            GoalCheck check = finisher.finish(ROOM_ID, USER_ID, false);

            // then
            assertThat(check.finished()).isTrue();
            assertThat(me(room).getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        }

        @Test
        @DisplayName("이미 끝난 참가자면 끝냈다고 답해 RUNNING_FINISHED를 다시 보내게 한다")
        void answersFinishedForAlreadyFinishedPlayer() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, finished(RunningPlayerStatus.COMPLETED,
                    RunningPlayerEndReason.GOAL_REACHED, PAST.plusMinutes(20))));

            // when
            GoalCheck check = finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then -> 클라가 로컬 트랙을 지울 수 있게 버퍼도 비운다
            assertThat(check.finished()).isTrue();
            verify(deleteRunningTrackPort).delete(ROOM_ID, new UserId(USER_ID));
            verifyNoInteractions(finishRunningPlayerPort);
        }

        @Test
        @DisplayName("확정하면 필터 결과를 기록하고, 사용자 종료는 자동 종료 판정을 세지 않는다")
        void recordsFilterOnUserFinish() {
            // given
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
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenShortTrack(jitteredTrack());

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
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenShortTrack(jitteredTrack());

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
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenShortTrack(new RunningTrack("raw", points));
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
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, finished(RunningPlayerStatus.COMPLETED,
                    RunningPlayerEndReason.GOAL_REACHED, PAST.plusMinutes(20))));

            // when
            finisher.finishOnGoal(ROOM_ID, USER_ID);

            // then -> 늦은 배치가 올 때마다 세면 확정 수가 부풀려진다
            verifyNoInteractions(recordRunningMetricPort);
        }
    }

    @Nested
    @DisplayName("탈퇴 정산 테스트 (D-89)")
    class AccountDeletionTest {

        private static final UUID SAGA = UUID.fromString("01a0f2d5-0000-7000-8000-000000000d01");

        @Captor
        private ArgumentCaptor<Optional<ParticipantResult>> cleanupCaptor;

        private ParticipantResult cleanedUp() {
            verify(publishAccountCleanupCompletedPort).publish(eq(SAGA), eq(USER_ID), cleanupCaptor.capture());
            return cleanupCaptor.getValue().orElseThrow();
        }

        @Test
        @DisplayName("뛰던 참가를 그 시점 거리로 확정하고 결과는 참가자 결과가 아니라 정리 완료에 싣는다")
        void publishesCleanupInsteadOfResult() {
            // given
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_801, 2.8));

            // when
            boolean settled = finisher.finishForAccountDeletion(ROOM_ID, USER_ID, SAGA);

            // then -> 따로 보내면 정리 완료가 먼저 닿아 삭제 뒤에 결과가 도착할 수 있다(D-91)
            assertThat(settled).isTrue();
            ParticipantResult result = cleanedUp();
            assertThat(result.player()).isSameAs(me(room));
            assertThat(result.player().getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
            assertThat(result.player().getEndReason()).contains(RunningPlayerEndReason.ACCOUNT_DELETION);
            assertThat(result.record()).isPresent();
            verifyNoInteractions(publishParticipantResultPort);
            verify(deleteRunningTrackPort).delete(ROOM_ID, new UserId(USER_ID));
        }

        @Test
        @DisplayName("목표에 못 미쳐도 미루지 않고 확정한다 — 제재 이탈 상태지만 쿨다운은 없다")
        void doesNotDeferShortRun() {
            // given -> 약 2,800m
            RunningRoom room = room(RunningRoomType.MATCH, TARGET);
            givenRoom(room);
            givenTrack(track(1_001, 2.8));

            // when
            finisher.finishForAccountDeletion(ROOM_ID, USER_ID, SAGA);

            // then
            ParticipantResult result = cleanedUp();
            assertThat(result.player().getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_PENALTY);
            assertThat(result.player().getCooldownUntil()).isEmpty();
        }

        @Test
        @DisplayName("이미 끝난 참가면 확정하지 않고 false를 돌려준다 — 그 결과는 참가자 결과로 이미 나갔다")
        void returnsFalseWhenAlreadyFinished() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET, 2, finished(RunningPlayerStatus.COMPLETED,
                    RunningPlayerEndReason.COMPLETED, PAST.plusMinutes(20))));

            // when & then
            assertThat(finisher.finishForAccountDeletion(ROOM_ID, USER_ID, SAGA)).isFalse();
            verifyNoInteractions(publishAccountCleanupCompletedPort, publishParticipantResultPort,
                    finishRunningPlayerPort);
        }

        @Test
        @DisplayName("다른 연결이 끝내는 중이면 잠그지 않고 처리 중 예외로 실패한다")
        void rejectsWhileLeaseHeld() {
            // given
            given(finishLeasePort.tryAcquire(ROOM_ID, new UserId(USER_ID))).willReturn(Optional.empty());

            // when & then -> 메인이 같은 saga로 다시 보내 그때 다시 정리한다
            assertThatThrownBy(() -> finisher.finishForAccountDeletion(ROOM_ID, USER_ID, SAGA))
                    .isInstanceOf(RunningFinishInProgressException.class);
            verifyNoInteractions(lockRunningRoomPort, publishAccountCleanupCompletedPort);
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
            verifyNoInteractions(lockRunningRoomPort, loadRunningTrackPort);
            verify(recordRunningMetricPort).finishInProgress(false);
            verify(finishLeasePort, never()).release(anyLong(), any(), any());
        }

        @Test
        @DisplayName("임대를 잡다 Redis가 끊기면 트랙 저장소 장애로 돌려보내고, 잠그지도 놓지도 않는다")
        void propagatesTrackUnavailableWhenLeaseStoreFails() {
            // given - 끝내기의 첫 Redis 호출이 실패한다. 어댑터가 트랙 읽기와 같은 예외로 바꿔 던진다
            given(finishLeasePort.tryAcquire(ROOM_ID, USER)).willThrow(new RunningTrackUnavailableException());

            // when & then - RUNNING_TRACK_UNAVAILABLE로 나가 앱이 저장소 문제로 안내하고 사용자가 다시 누른다
            assertThatThrownBy(() -> finisher.finish(ROOM_ID, USER_ID, true))
                    .isInstanceOf(RunningTrackUnavailableException.class);
            verifyNoInteractions(lockRunningRoomPort, saveGpsTrackPort, loadWeatherPort);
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
            assertThat(result.remainingMeters()).isZero();
            verifyNoInteractions(lockRunningRoomPort, saveGpsTrackPort, loadWeatherPort);
            verify(recordRunningMetricPort).finishInProgress(true);
        }

        @Test
        @DisplayName("확정을 저장한 뒤에 자기 토큰으로 임대를 놓는다")
        void releasesOwnLeaseAfterConfirm() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 확정 전에 놓으면 그 사이 들어온 종료가 봉인을 다시 한다
            InOrder inOrder = inOrder(finishLeasePort, saveGpsTrackPort, createRunningRecordPort,
                    finishRunningPlayerPort);
            inOrder.verify(finishLeasePort).tryAcquire(ROOM_ID, USER);
            inOrder.verify(saveGpsTrackPort).save(any());
            inOrder.verify(createRunningRecordPort).create(any());
            inOrder.verify(finishRunningPlayerPort).finish(any(), any());
            inOrder.verify(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);
        }

        @Test
        @DisplayName("S3 원본 업로드는 판정과 확정의 잠금 사이, 잠금 밖에서 한다")
        void uploadsBetweenJudgeAndConfirmLocks() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            givenTrack(track(1_801, 2.8));

            // when
            finish();

            // then -> 판정과 확정이 각자 방을 잠그고, 업로드·날씨는 그 사이다(run 14 원인 제거)
            InOrder inOrder = inOrder(lockRunningRoomPort, saveGpsTrackPort, loadWeatherPort,
                    createRunningRecordPort);
            inOrder.verify(lockRunningRoomPort).lockById(new RunningRoomId(ROOM_ID));
            inOrder.verify(saveGpsTrackPort).save(any());
            inOrder.verify(loadWeatherPort).load(anyDouble(), anyDouble(), any());
            inOrder.verify(lockRunningRoomPort).lockById(new RunningRoomId(ROOM_ID));
            inOrder.verify(createRunningRecordPort).create(any());
            // 판정 트랙 한 번만 읽는다 — 확정이 다시 읽으면 올린 원본과 기록이 다른 트랙에서 나온다
            verify(loadRunningTrackPort, times(1)).load(ROOM_ID, USER);
        }

        @Test
        @DisplayName("판정과 확정 사이에 다른 종료가 먼저 끝냈으면 기록을 저장하지 않는다")
        void skipsSaveWhenFinishedInBetween() {
            // given -> 판정 때는 RUNNING, 확정 때는 다른 연결 등이 먼저 확정해 둔 상태
            given(lockRunningRoomPort.lockById(new RunningRoomId(ROOM_ID)))
                    .willReturn(Optional.of(room(RunningRoomType.MATCH, TARGET)),
                            Optional.of(room(RunningRoomType.MATCH, TARGET, 2, finished(
                                    RunningPlayerStatus.COMPLETED, RunningPlayerEndReason.COMPLETED,
                                    PAST.plusMinutes(20)))));
            givenTrack(track(1_801, 2.8));

            // when
            GoalCheck result = finisher.finish(ROOM_ID, USER_ID, true);

            // then -> 이미 끝났으니 ack만 다시 — 기록이 두 번 남지 않는다
            assertThat(result.finished()).isTrue();
            verify(createRunningRecordPort, never()).create(any());
            verify(finishRunningPlayerPort, never()).finish(any(), any());
            verify(deleteRunningTrackPort).delete(ROOM_ID, USER);
            verify(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);
        }

        @Test
        @DisplayName("목표 미달로 미루면 S3·날씨를 부르지 않고 임대를 놓는다")
        void releasesWithoutSealWhenPending() {
            // given -> 2,800m — 목표 5,000m에 못 미친다
            givenRoom(room(RunningRoomType.MATCH, TARGET));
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
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadRunningTrackPort.load(ROOM_ID, USER)).willReturn(track(30, 2.8));

            // when
            finish();

            // then -> 주인 없는 원본 객체를 남기지 않는다
            verifyNoInteractions(saveGpsTrackPort, loadWeatherPort, createRunningRecordPort);
            verify(finishRunningPlayerPort).finish(any(), any());
        }

        @Test
        @DisplayName("판정이 실패해도 임대를 놓는다")
        void releasesWhenJudgeFails() {
            // given -> 이 방의 참가자가 아니다
            givenRoom(room(RunningRoomType.MATCH, TARGET, 1,
                    active(OTHER_PLAYER_ID, OTHER_USER_ID, RunningPlayerStatus.RUNNING)));

            // when & then -> 안 놓으면 TTL까지 이 러너의 끝내기가 막힌다
            assertThatThrownBy(RunningFinisherTest.this::finish).isInstanceOf(NotRoomPlayerException.class);
            verify(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);
        }

        @Test
        @DisplayName("S3 업로드가 실패하면 저장하지 않고 임대를 놓는다")
        void releasesWhenSealFails() {
            // given
            givenRoom(room(RunningRoomType.MATCH, TARGET));
            given(loadRunningTrackPort.load(ROOM_ID, USER)).willReturn(track(1_801, 2.8));
            willThrow(new IllegalStateException("S3 down")).given(saveGpsTrackPort).save(any());

            // when & then -> 확정되지 않았으니 다음 시도가 처음부터 다시 한다
            assertThatThrownBy(RunningFinisherTest.this::finish).isInstanceOf(IllegalStateException.class);
            verifyNoInteractions(createRunningRecordPort, finishRunningPlayerPort, deleteRunningTrackPort);
            verify(finishLeasePort).release(ROOM_ID, USER, LEASE_TOKEN);
        }

        @Test
        @DisplayName("임대 해제가 실패해도 이미 확정한 종료는 성공으로 답한다")
        void keepsConfirmedFinishWhenReleaseFails() {
            // given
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
