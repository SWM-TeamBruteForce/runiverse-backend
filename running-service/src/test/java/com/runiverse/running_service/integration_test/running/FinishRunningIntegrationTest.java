package com.runiverse.running_service.integration_test.running;

import com.runiverse.running_service.application.running.exception.RunningFinishInProgressException;
import com.runiverse.running_service.application.auth.command.signup.SignUpCommand;
import com.runiverse.running_service.application.auth.command.signup.SignUpHandler;
import com.runiverse.running_service.application.running.command.finish.FinishRunningCommand;
import com.runiverse.running_service.application.running.command.combo.RunningComboSignal;
import com.runiverse.running_service.application.running.command.finish.FinishRunningHandler;
import com.runiverse.running_service.application.running.command.location.UpdateRunningFinishJudge;
import com.runiverse.running_service.application.running.command.location.UpdateRunningLocationCommand;
import com.runiverse.running_service.application.running.command.location.UpdateRunningLocationHandler;
import com.runiverse.running_service.application.running.command.location.UpdateRunningLocationResult;
import com.runiverse.running_service.application.running.command.solo.OpenSoloRoomCommand;
import com.runiverse.running_service.application.running.command.solo.OpenSoloRoomHandler;
import com.runiverse.running_service.application.running.command.start.StartRunningCommand;
import com.runiverse.running_service.application.running.command.start.StartRunningHandler;
import com.runiverse.running_service.application.running.command.status.ChangeLiveRunningStatusCommand;
import com.runiverse.running_service.application.running.command.status.ChangeLiveRunningStatusHandler;
import com.runiverse.running_service.application.running.common.GoalCheck;
import com.runiverse.running_service.application.running.common.LiveRunningStatusChanger;
import com.runiverse.running_service.application.running.common.RunningFinishProperties;
import com.runiverse.running_service.application.running.common.RunningFinisher;
import com.runiverse.running_service.application.running.common.RunningAvgPaceRecalculator;
import com.runiverse.running_service.application.running.common.RunningFinishSteps;
import com.runiverse.running_service.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_service.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_service.application.running.port.out.RunningComboUpdate;
import com.runiverse.running_service.application.running.port.out.RunningProgress;
import com.runiverse.running_service.application.running.port.out.TrackPoint;
import com.runiverse.running_service.application.user.command.onboarding.CompleteOnboardingCommand;
import com.runiverse.running_service.application.user.command.onboarding.CompleteOnboardingHandler;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.RunningPlayer;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.record.RunningRecord;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.RunningRoom.SessionDraft;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_service.infrastructure.metrics.running.RunningMetricAdapter;
import com.runiverse.running_service.integration_test.IntegrationTestSupport;
import com.runiverse.running_service.integration_test.fake.RoomConfirmedPublishers;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.runiverse.running_service.support.TrackFilterFixtures.DEFAULT_PROPERTIES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("러닝 종료 통합 테스트")
public class FinishRunningIntegrationTest extends IntegrationTestSupport {

    private static final String PASSWORD = "Password123!";
    private static final String EMAIL = "runner@runiverse.com";
    private static final String NICKNAME = "러너킴";
    private static final int AVG_PACE = 330;                     // 5분 30초/km
    private static final BigDecimal WEIGHT = new BigDecimal("70.0");
    private static final LocalDateTime TRACK_START = LocalDateTime.of(2026, 8, 27, 19, 0, 0);
    // TrackDistance와 같은 지구 반경 — 어긋나면 의도한 거리와 측정 거리가 벌어진다
    private static final double METERS_PER_DEGREE = Math.toRadians(1) * 6_371_008.8;

    // 운영 설정과 같은 값
    // 조기 종료 제재로 매칭 신청이 막히는 기간 — 이 테스트의 주제는 아니다
    private static final Duration COOLDOWN = Duration.ofMinutes(20);
    private static final RunningFinishProperties PROPERTIES = new RunningFinishProperties(
            0.8, 10, 100, 60, 3.0, COOLDOWN);

    private SignUpHandler signUpHandler;
    private CompleteOnboardingHandler completeOnboardingHandler;
    private OpenSoloRoomHandler openSoloRoomHandler;
    private StartRunningHandler startRunningHandler;
    private UpdateRunningLocationHandler updateRunningLocationHandler;
    private ChangeLiveRunningStatusHandler changeLiveRunningStatusHandler;
    private FinishRunningHandler handler;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        signUpHandler = newSignUpHandler();
        completeOnboardingHandler = new CompleteOnboardingHandler(
                userStore,        // LoadUserByIdPort
                onboardingStore,  // ExistsOnboardingPort
                onboardingStore,  // CheckNicknameDuplicatePort
                onboardingStore   // SaveOnboardingPort
        );
        openSoloRoomHandler = new OpenSoloRoomHandler(
                runningStore,     // ExistsActiveRunningPlayerPort
                onboardingStore,  // LoadUserAvgPacePort
                runningStore,     // CreateRunningPlayerPort
                runningStore,     // CreateRunningRoomPort
                RoomConfirmedPublishers.legacy(),
                anyUser -> false   // CheckAccountDeletingPort — 탈퇴 처리 중인 사용자가 없다
        );
        startRunningHandler = new StartRunningHandler(
                runningStore,     // LockRunningPlayerPort
                runningStore,     // LockRunningRoomPort
                runningStore,     // UpdateRunningRoomPort
                runningStore      // UpdateRunningPlayerPort
        );
        RunningFinisher runningFinisher = new RunningFinisher(
                finishLeaseStore, // FinishLeasePort
                new RunningFinishSteps(
                        runningStore, // LockRunningRoomPort
                        runningStore, // LockRunningPlayerPort
                        runningTrackStore, // LoadRunningTrackPort
                        onboardingStore, // LoadUserWeightPort
                        runningRecordStore, // CreateRunningRecordPort
                        runningStore, // UpdateRunningPlayerPort
                        runningTrackStore, // DeleteRunningTrackPort
                        runningStore, // ExistsRunningPlayerPort
                        runningStore, // UpdateRunningRoomPort
                        (userId, cooldown) -> { }, // StartMatchCooldownPort
                        runningRecordStore, // ExistsRunningRecordPort
                        new RunningAvgPaceRecalculator(runningRecordStore, onboardingStore),
                        new LiveRunningStatusChanger( liveRunningStatusStore, runningDistanceStore, runningProgressPublisher), // LiveRunningStatusChanger
                        newRunningComboArchiver(), // RunningComboArchiver
                        runningComboStore, // MarkRunningComboFinishedPort
                        event -> { }, // ApplicationEventPublisher
                        PROPERTIES, // RunningFinishProperties
                        DEFAULT_PROPERTIES, // TrackFilterProperties
                        new RunningMetricAdapter(meterRegistry)), // RecordRunningMetricPort
                gpsTrackUploader, // SaveGpsTrackPort
                weatherProvider, // LoadWeatherPort
                PROPERTIES, // RunningFinishProperties
                new RunningMetricAdapter(meterRegistry));
        updateRunningLocationHandler = new UpdateRunningLocationHandler(
                runningTrackStore,     // AppendRunningTrackPort
                runningDistanceStore,  // LoadRunningDistancePort
                runningDistanceStore,  // SaveRunningDistancePort
                liveRunningStatusStore,   // ChangeLiveRunningStatusPort
                liveRunningStatusStore,   // LoadLiveRunningStatusPort
                runningProgressPublisher, // PublishRunningProgressPort
                newUpdateRunningComboJudge(),
                new UpdateRunningFinishJudge(runningFinisher),
                DEFAULT_PROPERTIES
        );
        changeLiveRunningStatusHandler = new ChangeLiveRunningStatusHandler(
                new LiveRunningStatusChanger( // LiveRunningStatusChanger
                        liveRunningStatusStore, runningDistanceStore, runningProgressPublisher),
                runningComboStore         // MarkRunningComboPausedPort
        );
        handler = new FinishRunningHandler(runningFinisher);
    }

    private UUID onboardedUser(String email, String nickname) {
        UUID userId = signUpHandler.handle(
                new SignUpCommand(issueVerificationTicket(email), PASSWORD)).userId();
        completeOnboardingHandler.handle(new CompleteOnboardingCommand(
                userId, nickname, "MALE", LocalDate.of(1998, 5, 20),
                AVG_PACE, WEIGHT, new BigDecimal("175.0")));
        return userId;
    }

    // 솔로 개시 → RUNNING_START까지. 여기까지가 RUNNING_FINISH의 전제다
    private Long runningRoom(UUID userId) {
        Long runningRoomId = openSoloRoomHandler.handle(
                new OpenSoloRoomCommand(userId)).runningRoomId();
        startRunningHandler.handle(new StartRunningCommand(userId, runningRoomId));
        return runningRoomId;
    }

    // 북쪽으로 초당 2.5m씩 달린 좌표를 실제 경로(WS 좌표 배치)로 밀어 넣는다
    private void runFor(UUID userId, Long runningRoomId, int count) {
        List<TrackPoint> points = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            points.add(new TrackPoint(i, 37.5 + i * 2.5 / METERS_PER_DEGREE, 127.0,
                    null, 5.0, null, null, 168, null, TRACK_START.plusSeconds(i), 0));
        }
        // 솔로 방은 목표 거리가 없다
        updateRunningLocationHandler.handle(
                new UpdateRunningLocationCommand(userId, runningRoomId, null, points));
    }

    // 센서 이상값 재현용 — 좌표·정확도는 정상이고 케이던스·고도·시각만 주입한다
    private static TrackPoint sensorPoint(int i, Integer cadenceSpm, Double altitudeMeters,
                                          LocalDateTime recordedAt) {
        return new TrackPoint(i, 37.5 + i * 2.5 / METERS_PER_DEGREE, 127.0,
                altitudeMeters, 5.0, null, null, cadenceSpm, null, recordedAt, 0);
    }

    private void runWith(UUID userId, Long runningRoomId, List<TrackPoint> points) {
        updateRunningLocationHandler.handle(
                new UpdateRunningLocationCommand(userId, runningRoomId, null, points));
    }

    private void finish(UUID userId, Long runningRoomId) {
        handler.handle(new FinishRunningCommand(runningRoomId, userId, false));
    }

    private RunningRoom storedRoom(Long runningRoomId) {
        return runningStore.findRoom(runningRoomId).orElseThrow();
    }

    private RunningPlayer storedPlayer(Long runningRoomId) {
        RunningPlayerId playerId = storedRoom(runningRoomId).getSessions().get(0)
                .getRunningPlayerId();
        return runningStore.findPlayer(playerId.value()).orElseThrow();
    }

    @Test
    @DisplayName("솔로 러닝을 끝내면 참가자·방·기록이 한 번에 확정된다")
    void finishesSoloRunning() {
        // given -> 약 1,000m를 뛰었다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);

        // when
        finish(userId, runningRoomId);

        // then -> 목표가 없는 솔로는 사용자가 끝낸 것이 곧 완주다
        assertThat(storedPlayer(runningRoomId).getStatus())
                .isEqualTo(RunningPlayerStatus.COMPLETED);
        assertThat(storedPlayer(runningRoomId).getDeletedAt()).isPresent();
        // 혼자 뛰었어도 CANCELLED가 아니라 FINISHED다
        assertThat(storedRoom(runningRoomId).getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
        assertThat(runningRecordStore.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 연결이 끝내는 중이면 확정하지 않고 거절한다 — 사용자가 다시 누르면 된다")
    void rejectsFinishWhileAnotherConnectionFinishes() {
        // given -> 다시 붙기 전 소켓이 같은 러닝의 봉인(S3·날씨)을 하는 중이다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);
        finishLeaseStore.hold(runningRoomId, new UserId(userId));

        // when & then -> RUNNING_TRACK_UNAVAILABLE로 나가 앱이 '다시 길게 눌러주세요'로 안내한다
        assertThatThrownBy(() -> finish(userId, runningRoomId))
                .isInstanceOf(RunningFinishInProgressException.class);
        assertThat(storedPlayer(runningRoomId).getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
        assertThat(runningRecordStore.size()).isZero();
        assertThat(meterRegistry.get("runiverse.running.finish.inprogress")
                .tag("trigger", "user").counter().count()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("끝낸 뒤에는 임대가 남지 않는다")
    void releasesLeaseAfterFinish() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);

        // when
        finish(userId, runningRoomId);

        // then -> 남으면 ack를 못 받은 클라의 재전송이 TTL까지 막힌다
        assertThat(finishLeaseStore.isHeld(runningRoomId, new UserId(userId))).isFalse();
        // 재전송은 이미 끝난 것으로 ack만 다시 받는다
        assertThatCode(() -> finish(userId, runningRoomId)).doesNotThrowAnyException();
        assertThat(runningRecordStore.size()).isEqualTo(1);
    }

    @Test
    @DisplayName("러닝을 끝내면 화면 상태가 FINISHED로 바뀌고 방에 알린다")
    void marksLiveStatusFinished() {
        // given -> 좌표 배치가 상태를 RUNNING으로 세워 둔다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);
        assertThat(liveRunningStatusStore.load(runningRoomId, new UserId(userId)))
                .contains(LiveRunningStatus.RUNNING);

        // when
        finish(userId, runningRoomId);

        // then -> 마지막 진행 통지가 FINISHED를 싣는다
        assertThat(liveRunningStatusStore.load(runningRoomId, new UserId(userId)))
                .contains(LiveRunningStatus.FINISHED);
        assertThat(runningProgressPublisher.publishedIn(runningRoomId).getLast().status())
                .isEqualTo(LiveRunningStatus.FINISHED);
    }

    @Test
    @DisplayName("끝난 뒤 연결이 끊겨도 FINISHED 그대로다")
    void keepsFinishedAfterDisconnect() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);
        finish(userId, runningRoomId);
        int publishedBefore = runningProgressPublisher.publishedIn(runningRoomId).size();

        // when -> 종료 ack를 받은 클라가 연결을 닫는다
        new LiveRunningStatusChanger(liveRunningStatusStore, runningDistanceStore, runningProgressPublisher)
                .change(runningRoomId, new UserId(userId), null, LiveRunningStatus.DISCONNECTED);

        // then -> 상대 화면에 '끊김'으로 퍼지지 않는다
        assertThat(liveRunningStatusStore.load(runningRoomId, new UserId(userId)))
                .contains(LiveRunningStatus.FINISHED);
        assertThat(runningProgressPublisher.publishedIn(runningRoomId)).hasSize(publishedBefore);
    }

    @Test
    @DisplayName("끝난 뒤 늦게 온 좌표는 버퍼에 다시 쌓지 않고 거리도 늘리지 않는다")
    void ignoresLateBatchAfterFinish() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);
        finish(userId, runningRoomId);
        double metersBefore = runningDistanceStore.loadDistance(runningRoomId, new UserId(userId)).meters();
        int publishedBefore = runningProgressPublisher.publishedIn(runningRoomId).size();

        // when -> 종료 ack 전에 이미 보낸 배치가 늦게 도착한다
        List<TrackPoint> late = List.of(
                sensorPoint(400, 168, null, TRACK_START.plusSeconds(400)),
                sensorPoint(401, 168, null, TRACK_START.plusSeconds(401)));
        UpdateRunningLocationResult result = updateRunningLocationHandler.handle(
                new UpdateRunningLocationCommand(userId, runningRoomId, null, late));

        // then -> 끝났다고 답해 클라가 로컬 트랙을 지우게 하고, 아무것도 남기지 않는다
        assertThat(result.finished()).isTrue();
        assertThat(runningTrackStore.isEmpty(runningRoomId, new UserId(userId))).isTrue();
        assertThat(runningDistanceStore.loadDistance(runningRoomId, new UserId(userId)).meters())
                .isEqualTo(metersBefore);
        assertThat(runningProgressPublisher.publishedIn(runningRoomId)).hasSize(publishedBefore);
    }

    @Test
    @DisplayName("다섯 번째 러닝부터 평균 페이스가 실측으로 갈아탄다")
    void updatesAvgPaceAfterFiveRunnings() {
        // given -> 온보딩에서 330초/km라고 신고했지만 실제로는 초당 2.5m(400초/km)로 뛴다
        UUID userId = onboardedUser(EMAIL, NICKNAME);

        // when -> 네 번까지 뛴다
        for (int i = 0; i < 4; i++) {
            runOnce(userId);
        }

        // then -> 표본이 덜 차 자기 신고값이 그대로 남는다
        assertThat(storedAvgPace(userId)).isEqualTo(AVG_PACE);

        // when -> 다섯 번째에 표본이 찬다
        runOnce(userId);

        // then -> 거리 합 ÷ 시간 합이 곧 400초/km다. 구간 경계에서 끊기는 만큼만 흔들린다
        assertThat(storedAvgPace(userId)).isBetween(395, 405);
    }

    // 솔로 개시 → 시작 → 약 1,000m 주행 → 종료. 기록 한 건이 남는다
    private void runOnce(UUID userId) {
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);
        finish(userId, runningRoomId);
    }

    private int storedAvgPace(UUID userId) {
        return onboardingStore.loadAvgPace(new UserId(userId)).orElseThrow().secondsPerKm();
    }

    @Test
    @DisplayName("확정한 지표가 기록에 그대로 남는다")
    void savesRecordMetrics() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);

        // when
        finish(userId, runningRoomId);

        // then -> 구간 경계가 10m라 997.5m는 990m에서 끊긴다
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();
        assertThat(record.getTotalDistance().meters()).isEqualTo(990);
        assertThat(record.getSplits()).hasSize(99);
        // 끊긴 곳 없이 달렸으니 조각 하나에 모든 구간이 붙는다
        assertThat(record.getSegments()).singleElement()
                .satisfies(segment -> assertThat(segment.getRoutePolyline().value()).isNotBlank());
        assertThat(record.getSplits()).allSatisfy(split ->
                assertThat(split.getSegmentNumber().value()).isEqualTo(1));
        assertThat(record.getGpsTrackKey().value())
                .isEqualTo("gps-tracks/%s/%d/2026-08-27.json".formatted(userId, runningRoomId));
        assertThat(record.getWeatherCode().value()).isZero();
        assertThat(record.getAvgCadence().orElseThrow().stepsPerMinute()).isEqualTo(168);
    }

    @Test
    @DisplayName("케이던스 오전송이 섞여도 정상 표본으로 기록을 만든다")
    void ignoresCadenceOutliers() {
        // given -> 누적 걸음수(8,500)가 케이던스 필드로 온다 — 안드로이드 오전송의 전형
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            points.add(sensorPoint(i, i % 100 == 0 ? 8_500 : 168, null, TRACK_START.plusSeconds(i)));
        }
        runWith(userId, runningRoomId, points);

        // when
        finish(userId, runningRoomId);

        // then -> 값 하나 때문에 기록이 사라지면 안 된다 — 케이던스는 정상 표본의 평균이다
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();
        assertThat(record.getAvgCadence().orElseThrow().stepsPerMinute()).isEqualTo(168);
    }

    @Test
    @DisplayName("케이던스 표본이 전부 범위 밖이면 케이던스만 비운다")
    void dropsCadenceWhenEverySampleIsOutOfRange() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            points.add(sensorPoint(i, 8_500, null, TRACK_START.plusSeconds(i)));
        }
        runWith(userId, runningRoomId, points);

        // when
        finish(userId, runningRoomId);

        // then -> 거리·시간·경로는 산다
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();
        assertThat(record.getAvgCadence()).isEmpty();
        assertThat(record.getTotalDistance().meters()).isEqualTo(990);
    }

    @Test
    @DisplayName("고도 글리치는 고도 지표만 비우고 기록은 만든다")
    void dropsElevationOnGlitch() {
        // given -> 기압계 튐 — 한 좌표만 고도 10,000,000m
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            points.add(sensorPoint(i, 168, i == 200 ? 10_000_000.0 : 10.0,
                    TRACK_START.plusSeconds(i)));
        }
        runWith(userId, runningRoomId, points);

        // when
        finish(userId, runningRoomId);

        // then
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();
        assertThat(record.getTotalElevationGain()).isEmpty();
        assertThat(record.getTotalDistance().meters()).isEqualTo(990);
    }

    @Test
    @DisplayName("int 범위를 넘는 고도 글리치도 래핑되지 않고 비워진다")
    void dropsElevationOnIntOverflowGlitch() {
        // given -> 2^32 + 정상값. int로 먼저 자르는 잘못된 구현은 0으로 래핑돼 검증을 통과해버린다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            points.add(sensorPoint(i, 168, i == 200 ? 4_294_967_306.0 : 10.0,
                    TRACK_START.plusSeconds(i)));
        }
        runWith(userId, runningRoomId, points);

        // when
        finish(userId, runningRoomId);

        // then
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();
        assertThat(record.getTotalElevationGain()).isEmpty();
    }

    @Test
    @DisplayName("한 점만 시계가 미래로 튄 트랙은 그 점만 빼고 기록한다")
    void dropsSinglePointWhoseClockJumps() {
        // given -> 경계(980m) 위의 점(392) 하나만 시각이 이틀 뒤다 — 단말 시계의 순간적인 튐.
        // 그 점으로 드나드는 두 칸은 트랙 필터가 거리·시간 모두 빼므로 경계 시각에 실리지 않는다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            points.add(sensorPoint(i, 168, null,
                    i == 392 ? TRACK_START.plusDays(2) : TRACK_START.plusSeconds(i)));
        }
        runWith(userId, runningRoomId, points);

        // when -> 예외가 새면 세션이 죽고 6시간 동안 종료가 안 된다
        finish(userId, runningRoomId);

        // then -> 기간이 이틀로 부풀지 않는다
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();
        assertThat(record.getPeriod().endAt()).isBefore(TRACK_START.plusMinutes(10));
        assertThat(record.getTotalDuration().seconds()).isLessThan(400);
        assertThat(storedPlayer(runningRoomId).getStatus())
                .isEqualTo(RunningPlayerStatus.COMPLETED);
    }

    @Test
    @DisplayName("중간에 한 점만 시계가 튀었다 돌아와도 그 점만 빼고 기록한다")
    void dropsSinglePointWhoseClockJumpsMidway() {
        // given -> 200번째 점 하나만 이틀 뒤다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            points.add(sensorPoint(i, 168, null,
                    i == 200 ? TRACK_START.plusDays(2) : TRACK_START.plusSeconds(i)));
        }
        runWith(userId, runningRoomId, points);

        // when
        finish(userId, runningRoomId);

        // then
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();
        assertThat(record.getPeriod().endAt()).isBefore(TRACK_START.plusMinutes(10));
        assertThat(record.getTotalDuration().seconds()).isLessThan(400);
        assertThat(storedPlayer(runningRoomId).getStatus())
                .isEqualTo(RunningPlayerStatus.COMPLETED);
    }

    @Test
    @DisplayName("중간부터 시계가 통째로 미래로 밀린 트랙은 기록 없이 상태만 확정한다")
    void confirmsStatusWhenClockShiftsForGood() {
        // given -> 200번째 점부터 끝까지 이틀 뒤로 밀린다 — 재부팅·시간대 변경의 전형.
        // 필터는 밀린 칸 하나만 빼지만, 이후 구간의 실제 시각이 이틀 뒤라 기록 기간이 하루를 넘는다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        List<TrackPoint> points = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            LocalDateTime at = TRACK_START.plusSeconds(i);
            points.add(sensorPoint(i, 168, null, i >= 200 ? at.plusDays(2) : at));
        }
        runWith(userId, runningRoomId, points);

        // when -> 예외가 새면 세션이 죽고 6시간 동안 종료가 안 된다
        finish(userId, runningRoomId);

        // then
        assertThat(runningRecordStore.size()).isZero();
        assertThat(storedPlayer(runningRoomId).getStatus())
                .isEqualTo(RunningPlayerStatus.COMPLETED);
    }

    @Test
    @DisplayName("종료하면 원본 트랙을 올리고 Redis 버퍼를 비운다")
    void uploadsTrackAndClearsBuffer() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);

        // when
        finish(userId, runningRoomId);

        // then
        assertThat(gpsTrackUploader.uploads()).hasSize(1);
        assertThat(gpsTrackUploader.uploads().get(0).raw()).startsWith("[[0,");
        assertThat(runningTrackStore.isEmpty(runningRoomId, new UserId(userId))).isTrue();
    }

    @Test
    @DisplayName("트랜잭션 동기화가 활성이면 트랙 삭제를 커밋 뒤로 미룬다")
    void deletesTrackOnlyAfterCommit() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);
        // 페이크 조립엔 트랜잭션이 없다 — 동기화만 수동으로 켜서 커밋 경계를 흉내 낸다
        TransactionSynchronizationManager.initSynchronization();
        try {
            // when
            finish(userId, runningRoomId);

            // then -> 커밋 전에 지우면 커밋 실패 시 재시도가 빈 트랙으로 0m 확정한다
            assertThat(runningTrackStore.isEmpty(runningRoomId, new UserId(userId))).isFalse();

            // when -> 커밋 성공을 흉내 낸다
            TransactionSynchronizationManager.getSynchronizations()
                    .forEach(TransactionSynchronization::afterCommit);

            // then
            assertThat(runningTrackStore.isEmpty(runningRoomId, new UserId(userId))).isTrue();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("롤백되면 트랙을 지우지 않는다 — 재시도가 같은 트랙으로 다시 확정한다")
    void keepsTrackOnRollback() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);
        TransactionSynchronizationManager.initSynchronization();
        try {
            finish(userId, runningRoomId);

            // when -> 커밋 실패를 흉내 낸다
            TransactionSynchronizationManager.getSynchronizations().forEach(synchronization ->
                    synchronization.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

            // then
            assertThat(runningTrackStore.isEmpty(runningRoomId, new UserId(userId))).isFalse();
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    @DisplayName("ack를 놓친 클라가 다시 보내도 기록은 하나뿐이다")
    void isIdempotent() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);
        finish(userId, runningRoomId);

        // when -> 재전송. 저장소가 UNIQUE(room, user)를 강제하므로 덮어쓰면 여기서 터진다
        finish(userId, runningRoomId);

        // then
        assertThat(runningRecordStore.size()).isEqualTo(1);
        assertThat(storedPlayer(runningRoomId).getStatus())
                .isEqualTo(RunningPlayerStatus.COMPLETED);
    }

    @Test
    @DisplayName("좌표가 하나도 없으면 기록 없이 상태만 확정한다")
    void confirmsStatusWithoutRecord() {
        // given -> 시작하자마자 끊긴 러닝
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);

        // when
        finish(userId, runningRoomId);

        // then -> 솔로는 목표가 없어 거리 0이어도 개인 상태는 완주로 확정된다
        assertThat(runningRecordStore.size()).isZero();
        assertThat(gpsTrackUploader.isEmpty()).isTrue();
        assertThat(storedPlayer(runningRoomId).getStatus())
                .isEqualTo(RunningPlayerStatus.COMPLETED);
        // 방은 갈린다 — 남길 기록이 하나도 없으면 완료로 남기지 않는다.
        // 개인 종료 상태와 방 행선지는 별개 판정이다
        assertThat(storedRoom(runningRoomId).getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
    }

    @Test
    @DisplayName("종료하면 활성 신청이 끝나 다음 러닝을 개시할 수 있다")
    void allowsNextRunAfterFinish() {
        // given -> 끝내지 않으면 AlreadyRunningException으로 막히는 자리다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runFor(userId, runningRoomId, 400);
        finish(userId, runningRoomId);

        // when
        Long nextRoomId = openSoloRoomHandler.handle(
                new OpenSoloRoomCommand(userId)).runningRoomId();

        // then -> deleted_at을 비우면 활성 신청으로 남아 여기서 걸린다
        assertThat(nextRoomId).isNotEqualTo(runningRoomId);
        assertThat(runningStore.roomCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("남의 방을 끝내려 하면 거부한다")
    void rejectsNonRoomPlayer() {
        // given -> 각자 자기 방을 열었다
        UUID owner = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(owner);
        UUID stranger = onboardedUser("stranger@runiverse.com", "낯선러너");

        // when & then
        assertThatThrownBy(() -> finish(stranger, runningRoomId))
                .isInstanceOf(NotRoomPlayerException.class);
        assertThat(storedPlayer(runningRoomId).getStatus())
                .isEqualTo(RunningPlayerStatus.RUNNING);
    }

    // 매칭 방의 목표 거리 — 자동 종료는 목표가 있는 방에서만 돈다
    private static final int TARGET_DISTANCE = 5_000;
    // 초당 2.5m라 약 5,250m — 목표를 넘긴다
    private static final int COMPLETING_POINTS = 2_101;

    // 시작 스케줄러가 STARTED로 올린 매칭 방. 좌표를 보내기 전에 RUNNING_START를 마친 상태다
    private Long startedMatchRoom(UUID... members) {
        LocalDateTime startAt = LocalDateTime.now().minusMinutes(1);
        List<SessionDraft> sessions = new ArrayList<>();
        for (UUID member : members) {
            RunningPlayer player = runningStore.create(RunningPlayer.builder()
                    .userId(member)
                    .status(RunningPlayerStatus.JOINED)
                    .avgPace(AVG_PACE)
                    .targetDistance(TARGET_DISTANCE)
                    .startAt(startAt)
                    .build());
            player.start();
            runningStore.update(player);
            sessions.add(new SessionDraft(new UserId(member),
                    player.getRunningPlayerId().orElseThrow(), 0, true));
        }
        RunningRoom room = runningStore.create(RunningRoom.builder()
                .type(RunningRoomType.MATCH)
                .status(RunningRoomStatus.STARTED)
                .startAt(startAt)
                .targetDistance(TARGET_DISTANCE)
                .avgPace(AVG_PACE)
                .currentPlayerCount(members.length)
                .maxPlayerCount(4)
                .sessions(sessions)
                .build());
        return room.getRunningRoomId().orElseThrow().value();
    }

    // WS 핸들러처럼 세션이 기억한 방의 목표를 실어 좌표 배치를 보낸다
    private UpdateRunningLocationResult runTowardTarget(UUID userId, Long runningRoomId, int count) {
        List<TrackPoint> points = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            points.add(new TrackPoint(i, 37.5 + i * 2.5 / METERS_PER_DEGREE, 127.0,
                    null, 5.0, null, null, 168, null, TRACK_START.plusSeconds(i), 0));
        }
        return updateRunningLocationHandler.handle(
                new UpdateRunningLocationCommand(userId, runningRoomId, TARGET_DISTANCE, points));
    }

    private RunningPlayer storedPlayer(Long runningRoomId, UUID userId) {
        RunningPlayerId playerId = storedRoom(runningRoomId).getSessions().stream()
                .filter(session -> session.isSameUser(new UserId(userId)))
                .findFirst()
                .orElseThrow()
                .getRunningPlayerId();
        return runningStore.findPlayer(playerId.value()).orElseThrow();
    }

    @Test
    @DisplayName("좌표 배치로 목표를 채우면 RUNNING_FINISH 없이 완주로 확정된다")
    void autoFinishesWhenTargetReached() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = startedMatchRoom(userId);

        // when -> 약 5,250m를 뛴 배치가 들어온다
        UpdateRunningLocationResult result = runTowardTarget(userId, runningRoomId, COMPLETING_POINTS);

        // then -> 끝났다고 돌려줘야 presentation이 RUNNING_FINISHED를 보낸다
        assertThat(result.finished()).isTrue();
        assertThat(storedPlayer(runningRoomId, userId).getStatus())
                .isEqualTo(RunningPlayerStatus.COMPLETED);
        // 혼자 남은 참가자가 끝났으니 방도 닫히고, 버퍼는 비워진다
        assertThat(storedRoom(runningRoomId).getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
        assertThat(runningTrackStore.isEmpty(runningRoomId, new UserId(userId))).isTrue();
    }

    @Test
    @DisplayName("자동 종료한 기록은 목표 지점에서 끊긴다")
    void autoFinishedRecordIsCutAtTarget() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = startedMatchRoom(userId);

        // when -> 목표를 약 250m 넘겨 뛰었다
        runTowardTarget(userId, runningRoomId, COMPLETING_POINTS);

        // then -> 넘친 거리는 기록에 넣지 않는다. 원본 트랙은 그대로 올라간다
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();
        assertThat(record.getTotalDistance().meters()).isEqualTo(TARGET_DISTANCE);
        assertThat(record.getSplits()).hasSize(TARGET_DISTANCE / 10);
        assertThat(gpsTrackUploader.isEmpty()).isFalse();
    }

    // 약 4,750m를 달린 뒤 제자리에서 2분 동안 3m씩 흔들린다 — 흔들림까지 센 누적(화면 거리)은 5km를 넘지만
    // 필터를 거친 확정 거리는 목표에 못 미친다
    private UpdateRunningLocationResult runThenJitter(UUID userId, Long runningRoomId) {
        List<TrackPoint> points = new ArrayList<>();
        int running = 1_900;
        for (int i = 0; i < running; i++) {
            points.add(new TrackPoint(i, 37.5 + i * 2.5 / METERS_PER_DEGREE, 127.0,
                    null, 5.0, null, null, 168, null, TRACK_START.plusSeconds(i), 0));
        }
        double stopLatitude = 37.5 + (running - 1) * 2.5 / METERS_PER_DEGREE;
        double metersPerDegreeLongitude = METERS_PER_DEGREE * Math.cos(Math.toRadians(37.5));
        for (int i = 1; i <= 120; i++) {
            double east = i % 2 == 0 ? 3.0 : -3.0;
            points.add(new TrackPoint(running - 1 + i, stopLatitude,
                    127.0 + east / metersPerDegreeLongitude, null, 5.0, null, null, 168, null,
                    TRACK_START.plusSeconds(running - 1 + i), 0));
        }
        return updateRunningLocationHandler.handle(
                new UpdateRunningLocationCommand(userId, runningRoomId, TARGET_DISTANCE, points));
    }

    @Test
    @DisplayName("화면으로는 다 뛰었지만 확정 거리가 모자라면 자동 종료는 조용히 넘기고, 사용자 종료는 남은 거리를 돌려준다")
    void defersUntilUserChoosesToQuit() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = startedMatchRoom(userId);

        // when -> 흔들림까지 센 누적이 목표를 넘어 자동 종료가 확정 거리로 다시 확인한다
        UpdateRunningLocationResult located = runThenJitter(userId, runningRoomId);

        // then -> 확정 거리가 모자라 끝내지 않는다 — 사용자가 아무것도 하지 않았으니 알릴 것도 없다
        assertThat(located.finished()).isFalse();
        assertThat(storedPlayer(runningRoomId, userId).getStatus())
                .isEqualTo(RunningPlayerStatus.RUNNING);

        // when -> 화면 거리를 보고 다 뛰었다며 종료를 누른다
        GoalCheck deferred = handler.handle(new FinishRunningCommand(runningRoomId, userId, false));

        // then -> 확정하지 않고 남은 거리를 돌려준다. 계속 뛰어야 하므로 버퍼도 그대로다
        assertThat(deferred.finished()).isFalse();
        assertThat(deferred.remainingMeters()).isBetween(245, 260);
        assertThat(storedPlayer(runningRoomId, userId).getStatus())
                .isEqualTo(RunningPlayerStatus.RUNNING);
        assertThat(runningRecordStore.size()).isZero();
        assertThat(runningTrackStore.isEmpty(runningRoomId, new UserId(userId))).isFalse();

        // when -> 남은 거리를 보고도 그만두기로 한다
        GoalCheck quit = handler.handle(new FinishRunningCommand(runningRoomId, userId, true));

        // then -> 그 시점 확정 거리로 바로 판정한다 — 목표의 95%라 제재 없는 조기 종료다
        assertThat(quit.finished()).isTrue();
        assertThat(storedPlayer(runningRoomId, userId).getStatus())
                .isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
        assertThat(runningRecordStore.find(runningRoomId, new UserId(userId))).isPresent();

        // then -> 자동 종료 미룸 1번, 사용자 종료 미룸 1번, 확정 1번이 각각 남는다
        assertThat(meterRegistry.get("runiverse.running.location.goal")
                .tag("decision", "pending").counter().count()).isEqualTo(1.0);
        assertThat(meterRegistry.get("runiverse.running.finish.goalpending").summary().count())
                .isEqualTo(1);
        assertThat(meterRegistry.get("runiverse.running.finish.filtered")
                .tag("filter", "stop").summary().totalAmount()).isPositive();
    }

    @Test
    @DisplayName("목표에 못 미친 좌표 배치는 러닝을 끝내지 않는다")
    void doesNotAutoFinishBelowTarget() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = startedMatchRoom(userId);

        // when -> 약 1,000m
        UpdateRunningLocationResult result = runTowardTarget(userId, runningRoomId, 400);

        // then
        assertThat(result.finished()).isFalse();
        assertThat(storedPlayer(runningRoomId, userId).getStatus())
                .isEqualTo(RunningPlayerStatus.RUNNING);
        assertThat(runningRecordStore.size()).isZero();
        assertThat(storedRoom(runningRoomId).getStatus()).isEqualTo(RunningRoomStatus.STARTED);
    }

    @Test
    @DisplayName("목표 없는 솔로 방은 얼마를 뛰어도 좌표 배치로 끝나지 않는다")
    void doesNotAutoFinishSoloRoom() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);

        // when -> 매칭 방이라면 끝났을 거리다
        runFor(userId, runningRoomId, COMPLETING_POINTS);

        // then -> 솔로는 사용자가 RUNNING_FINISH를 보내야 끝난다
        assertThat(storedPlayer(runningRoomId).getStatus())
                .isEqualTo(RunningPlayerStatus.RUNNING);
        assertThat(runningRecordStore.size()).isZero();
    }

    @Test
    @DisplayName("먼저 목표를 채운 사람만 끝나고 방은 남은 사람이 끝날 때까지 열려 있다")
    void keepsRoomOpenUntilLastRunnerFinishes() {
        // given
        UUID first = onboardedUser(EMAIL, NICKNAME);
        UUID second = onboardedUser("second@runiverse.com", "두번째러너");
        Long runningRoomId = startedMatchRoom(first, second);

        // when -> 첫 번째 러너만 목표를 넘겼다
        runTowardTarget(first, runningRoomId, COMPLETING_POINTS);
        runTowardTarget(second, runningRoomId, 400);

        // then
        assertThat(storedPlayer(runningRoomId, first).getStatus())
                .isEqualTo(RunningPlayerStatus.COMPLETED);
        assertThat(storedPlayer(runningRoomId, second).getStatus())
                .isEqualTo(RunningPlayerStatus.RUNNING);
        assertThat(storedRoom(runningRoomId).getStatus()).isEqualTo(RunningRoomStatus.STARTED);
    }

    @Test
    @DisplayName("먼저 끝낸 사람과의 콤보는 남은 사람의 다음 배치에서 끊긴다")
    void breaksComboWithFinishedRunner() {
        // given -> 두 사람이 나란히 달려 콤보가 붙었다
        UUID first = onboardedUser(EMAIL, NICKNAME);
        UUID second = onboardedUser("second@runiverse.com", "두번째러너");
        Long runningRoomId = startedMatchRoom(first, second);
        runTowardTarget(first, runningRoomId, 400);
        runTowardTarget(second, runningRoomId, 400);
        assertThat(runningComboPublisher.publishedIn(runningRoomId).getLast().relations()).hasSize(1);

        // when -> 첫 번째 러너가 조기 종료하고, 두 번째 러너가 새 좌표 하나를 더 보낸다
        handler.handle(new FinishRunningCommand(runningRoomId, first, true));
        runTowardTarget(second, runningRoomId, 401);

        // then -> 끝낸 사람은 좌표가 끊겨도 보류로 남지 않는다. 관계가 빠진 것이 곧 끊김 통지다
        RunningComboUpdate update = runningComboPublisher.publishedIn(runningRoomId).getLast();
        assertThat(update.recipients()).contains(second);
        assertThat(update.relations()).isEmpty();
    }

    @Test
    @DisplayName("먼저 끝낸 사람의 늦은 좌표가 판정에 들어와도 콤보가 다시 붙지 않는다")
    void keepsComboBrokenAfterLateBatchFromFinishedRunner() {
        // given -> 콤보가 붙었다가 첫 번째 러너의 종료로 끊겼다
        UUID first = onboardedUser(EMAIL, NICKNAME);
        UUID second = onboardedUser("second@runiverse.com", "두번째러너");
        Long runningRoomId = startedMatchRoom(first, second);
        runTowardTarget(first, runningRoomId, 400);
        runTowardTarget(second, runningRoomId, 400);
        handler.handle(new FinishRunningCommand(runningRoomId, first, true));
        runTowardTarget(second, runningRoomId, 401);
        assertThat(runningComboPublisher.publishedIn(runningRoomId).getLast().relations()).isEmpty();

        // when -> 종료 직후 상태 조회가 실패한 틈에 첫 번째 러너의 늦은 배치가 판정까지 통과했다.
        //         누적 거리는 상대(좌표 401개 × 2.5m)와 같아 창 안이다
        newUpdateRunningComboJudge().judge(runningRoomId, new UserId(first),
                new RunningComboSignal(401 * 2.5, true, true, false));

        // then -> 일시정지와 달리 좌표가 와도 풀리지 않는다
        assertThat(runningComboPublisher.publishedIn(runningRoomId).getLast().relations()).isEmpty();
    }

    @Test
    @DisplayName("자동 종료 뒤 늦게 온 배치와 RUNNING_FINISH는 기록을 덮어쓰지 않는다")
    void ignoresLateBatchAndFinishAfterAutoFinish() {
        // given -> 목표를 채워 이미 끝났다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = startedMatchRoom(userId);
        runTowardTarget(userId, runningRoomId, COMPLETING_POINTS);

        // when -> 전송 중이던 배치가 늦게 도착하고, 클라도 RUNNING_FINISH를 보낸다
        UpdateRunningLocationResult late = runTowardTarget(userId, runningRoomId, COMPLETING_POINTS);
        finish(userId, runningRoomId);

        // then -> 늦은 배치도 끝났다고 돌려줘 클라가 로컬 트랙을 지울 수 있다. 기록은 하나뿐이다
        assertThat(late.finished()).isTrue();
        assertThat(runningRecordStore.size()).isEqualTo(1);
        assertThat(storedPlayer(runningRoomId, userId).getStatus())
                .isEqualTo(RunningPlayerStatus.COMPLETED);
        // 늦은 배치가 다시 쌓은 버퍼도 멱등 경로가 비운다
        assertThat(runningTrackStore.isEmpty(runningRoomId, new UserId(userId))).isTrue();
    }

    // 일시정지 시나리오 — 초당 2.5m로 200초를 달리다 일시정지하고, 60초 동안 150m를 옮겨 재개한 뒤 다시 200초를 달린다.
    // 앱은 일시정지 동안 좌표를 모으지 않고, 재개 뒤 좌표에는 하나 올린 구간 번호를 붙인다
    private static final int LEG_POINTS = 200;
    private static final int PAUSED_SECONDS = 60;
    private static final double MOVED_WHILE_PAUSED_METERS = 150.0;
    // 두 구간에서 실제로 달린 거리 — 199칸 × 2.5m씩 두 번
    private static final int RUN_METERS = 995;

    private static List<TrackPoint> legBeforePause() {
        List<TrackPoint> points = new ArrayList<>(LEG_POINTS);
        for (int i = 0; i < LEG_POINTS; i++) {
            points.add(new TrackPoint(i, 37.5 + i * 2.5 / METERS_PER_DEGREE, 127.0,
                    null, 5.0, null, null, 168, null, TRACK_START.plusSeconds(i), 0));
        }
        return points;
    }

    // 일시정지 직전 좌표에서 옮긴 거리와 멈춘 시간만큼 떨어진 곳에서 이어 달린다
    private static List<TrackPoint> legAfterResume() {
        double resumeNorth = (LEG_POINTS - 1) * 2.5 + MOVED_WHILE_PAUSED_METERS;
        int resumeSecond = LEG_POINTS - 1 + PAUSED_SECONDS;
        List<TrackPoint> points = new ArrayList<>(LEG_POINTS);
        for (int i = 0; i < LEG_POINTS; i++) {
            points.add(new TrackPoint(LEG_POINTS + i, 37.5 + (resumeNorth + i * 2.5) / METERS_PER_DEGREE, 127.0,
                    null, 5.0, null, null, 168, null, TRACK_START.plusSeconds(resumeSecond + i), 1));
        }
        return points;
    }

    private void changeStatus(UUID userId, Long runningRoomId, LiveRunningStatus status) {
        changeLiveRunningStatusHandler.handle(
                new ChangeLiveRunningStatusCommand(userId, runningRoomId, null, status));
    }

    @Test
    @DisplayName("일시정지 중 이동한 거리는 진행 거리에 들어가지 않고, 재개하면 상태가 RUNNING으로 돌아온다")
    void excludesDistanceMovedWhilePaused() {
        // given -> 첫 구간을 달리고 일시정지했다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runWith(userId, runningRoomId, legBeforePause());
        changeStatus(userId, runningRoomId, LiveRunningStatus.PAUSED);
        assertThat(runningProgressPublisher.publishedIn(runningRoomId).getLast().status())
                .isEqualTo(LiveRunningStatus.PAUSED);

        // when -> 150m 떨어진 곳에서 재개하고 다시 달린다
        changeStatus(userId, runningRoomId, LiveRunningStatus.RUNNING);
        runWith(userId, runningRoomId, legAfterResume());

        // then -> 상대 화면의 거리에 옮긴 150m가 섞이지 않는다
        RunningProgress last = runningProgressPublisher.publishedIn(runningRoomId).getLast();
        assertThat(last.distanceMeters()).isEqualTo(RUN_METERS);
        assertThat(last.status()).isEqualTo(LiveRunningStatus.RUNNING);
    }

    @Test
    @DisplayName("일시정지 중 재연결해 트랙 전체를 다시 보내도 거리가 늘지 않고 일시정지가 풀리지 않는다")
    void keepsPausedWhenTrackIsResentWhilePaused() {
        // given -> 첫 구간을 달리고 일시정지했다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        List<TrackPoint> beforePause = legBeforePause();
        runWith(userId, runningRoomId, beforePause);
        changeStatus(userId, runningRoomId, LiveRunningStatus.PAUSED);
        int pausedDistance = runningProgressPublisher.publishedIn(runningRoomId).getLast().distanceMeters();

        // when -> 재연결한 앱이 로컬 트랙 전체를 150점씩 나눠 다시 보낸다
        runWith(userId, runningRoomId, beforePause.subList(0, 150));
        runWith(userId, runningRoomId, beforePause.subList(150, LEG_POINTS));

        // then -> 이미 받은 좌표뿐이다. 풀리면 멈춘 사람이 상대 화면에 다시 달리는 것으로 보인다
        RunningProgress last = runningProgressPublisher.publishedIn(runningRoomId).getLast();
        assertThat(last.distanceMeters()).isEqualTo(pausedDistance);
        assertThat(last.status()).isEqualTo(LiveRunningStatus.PAUSED);
        assertThat(liveRunningStatusStore.load(runningRoomId, new UserId(userId)))
                .contains(LiveRunningStatus.PAUSED);
    }

    @Test
    @DisplayName("종료 기록은 일시정지 중 이동을 거리·시간에서 빼고 경로를 두 조각으로 남긴다")
    void recordExcludesMovementWhilePaused() {
        // given -> 일시정지를 사이에 두고 두 구간을 달렸다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = runningRoom(userId);
        runWith(userId, runningRoomId, legBeforePause());
        changeStatus(userId, runningRoomId, LiveRunningStatus.PAUSED);
        changeStatus(userId, runningRoomId, LiveRunningStatus.RUNNING);
        runWith(userId, runningRoomId, legAfterResume());

        // when
        finish(userId, runningRoomId);

        // then -> 러닝 중 거리(995m)와 같은 기준이다. 구간 경계가 10m라 990m에서 끊긴다
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();
        assertThat(record.getTotalDistance().meters()).isEqualTo(990);
        // 멈춘 60초는 빠지고 990m를 초당 2.5m로 뛴 시간만 남는다
        assertThat(record.getTotalDuration().seconds()).isEqualTo(396);
        assertThat(record.getSegments())
                .extracting(segment -> segment.getSegmentNumber().value())
                .containsExactly(1, 2);
    }
}
