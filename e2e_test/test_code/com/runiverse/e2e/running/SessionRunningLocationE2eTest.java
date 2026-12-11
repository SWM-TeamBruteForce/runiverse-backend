package com.runiverse.e2e.running;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.RunningWebSocket;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

// 세션 러닝 좌표 받기(M3 5-1) — 좌표 배치는 세션 Redis에 쌓이고 누적 거리가 방 채널로 상대에게 간다.
// 다시 붙으면 RUNNING_STARTED가 이어 쓸 번호 · 일시정지 구간 · 거리를 돌려준다.
// 콤보 · 목표 도달 종료 · 일시정지는 뒤 단계라 여기서 보지 않는다.
// 두 사람 방은 메인 매칭으로 만들고 확정만 Kafka에 직접 넣는다(E2eTestSupport.openPairRoomOnSession)
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 러닝 좌표 E2E 테스트")
class SessionRunningLocationE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(6);
    private static final int DISTANCE = 3000;
    private static final Duration PROGRESS_TIMEOUT = Duration.ofSeconds(10);
    // 5m × 10구간 = 50m — 2초 간격이라 초속 2.5m, 필터(정지 · 속도 · 정확도)에 걸리지 않는다
    private static final int POINTS_PER_BATCH = 11;
    private static final int SECONDS_PER_STEP = 2;
    private static final double METERS_PER_STEP = 5.0;
    private static final int BATCH_METERS = 50;
    private static final int DISTANCE_TOLERANCE_METERS = 5;
    private static final double METERS_PER_LATITUDE_DEGREE = 111_320.0;
    private static final double START_LATITUDE = 37.5665;
    private static final double START_LONGITUDE = 126.9780;
    private static final int PACE_SECONDS_PER_KM = 400;

    // 한 테스트 안의 모든 좌표가 같은 기준시각을 써야 간격이 어긋나지 않는다 — JUnit은 테스트마다 인스턴스를 새로 만든다
    private final LocalDateTime trackStartAt = LocalDateTime.now(APP_ZONE).minusMinutes(1);

    @Test
    @DisplayName("[같은 인스턴스] 좌표를 보내면 상대가 누적 거리 · 페이스를 RUNNING으로 받고, 같은 배치를 다시 보내도 거리가 늘지 않는다")
    void progressReachesPartner() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(youngheeSocket, room);

            // when
            sendBatch(youngheeSocket, 0);

            // then
            Map<String, Object> progress = awaitMovedProgress(chulsuSocket, younghee);
            assertThat(meters(progress)).isCloseTo(BATCH_METERS, within(DISTANCE_TOLERANCE_METERS));
            assertThat(progress.get("currentPaceSecondsPerKm")).isEqualTo(PACE_SECONDS_PER_KM);
            assertThat(progress.get("status")).isEqualTo("RUNNING");

            // when - 응답을 못 받은 앱이 같은 배치를 다시 보낸다
            sendBatch(youngheeSocket, 0);

            // then - 이미 센 순번은 건너뛴다
            Map<String, Object> resent = awaitProgressOf(chulsuSocket, younghee);
            assertThat(meters(resent)).isEqualTo(meters(progress));
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 다시 붙으면 이어 쓸 번호 · 일시정지 구간 · 거리를 돌려주고, 이어 보낸 좌표가 거리에 더해진다")
    void reconnectContinuesTrack() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken())) {
            start(chulsuSocket, room);
            try (RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
                Map<String, Object> first = start(youngheeSocket, room);
                assertThat(((Number) first.get("nextSequence")).longValue()).isZero();
                sendBatch(youngheeSocket, 0);
                awaitMovedProgress(chulsuSocket, younghee);
            }

            // when - 영희가 다시 붙는다
            try (RunningWebSocket youngheeAgain = connectSessionRunningWebSocket(younghee.accessToken())) {
                Map<String, Object> resumed = start(youngheeAgain, room);

                // then
                assertThat(((Number) resumed.get("nextSequence")).longValue()).isEqualTo(POINTS_PER_BATCH);
                assertThat(((Number) resumed.get("pauseSegment")).intValue()).isZero();
                Map<?, ?> me = playerOf(resumed, younghee);
                assertThat(((Number) me.get("distanceMeters")).intValue())
                        .isCloseTo(BATCH_METERS, within(DISTANCE_TOLERANCE_METERS));
                assertThat(me.get("currentPaceSecondsPerKm")).isEqualTo(PACE_SECONDS_PER_KM);

                // when - 받은 번호부터 이어 보낸다. 앞 배치의 마지막 좌표와 이어진 구간도 센다
                sendBatch(youngheeAgain, POINTS_PER_BATCH);

                // then - 끊김 · 다시 시작 통지(거리 그대로)는 건너뛴다. 0 ~ 21번 = 21구간
                Map<String, Object> continued = awaitProgressReaching(
                        chulsuSocket, younghee, BATCH_METERS + DISTANCE_TOLERANCE_METERS + 1);
                assertThat(meters(continued)).isCloseTo(
                        (int) (2 * (POINTS_PER_BATCH - 1) * METERS_PER_STEP + METERS_PER_STEP),
                        within(DISTANCE_TOLERANCE_METERS));
            }
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 대기 입장만 한 소켓의 좌표는 RUNNING_NOT_STARTED다 — 상대에게 진행이 가지 않는다")
    void waitOnlySocketCannotSendLocations() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(20, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            youngheeSocket.send("RUNNING_WAIT", Map.of("runningRoomId", room));
            youngheeSocket.await("RUNNING_WAITING");

            // when
            sendBatch(youngheeSocket, 0);

            // then
            Map<String, Object> error = youngheeSocket.awaitErrorPayload();
            assertThat(error.get("code")).isEqualTo("RUNNING_NOT_STARTED");
            assertThat(error.get("sourceType")).isEqualTo("RUNNING_LOCATION_UPDATE");
            assertThat(chulsuSocket.drainFor(Duration.ofSeconds(2)))
                    .filteredOn(message -> "RUNNING_PROGRESS_UPDATED".equals(message.get("event")))
                    .map(SessionRunningLocationE2eTest::data)
                    .noneMatch(progress -> younghee.userId().equals(progress.get("userId")));
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 세션 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션에 붙은 상대의 누적 거리가 방 채널을 건너 온다")
        void progressCrossesInstances() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(21, 0), DISTANCE, startedMinuteAgo());

            try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocketOn(sessionDirectUrl(), chulsu.accessToken());
                 RunningWebSocket youngheeSocket =
                         connectSessionRunningWebSocketOn(secondSessionDirectUrl(), younghee.accessToken())) {
                start(chulsuSocket, room);
                start(youngheeSocket, room);

                // when
                sendBatch(youngheeSocket, 0);

                // then
                assertThat(meters(awaitMovedProgress(chulsuSocket, younghee)))
                        .isCloseTo(BATCH_METERS, within(DISTANCE_TOLERANCE_METERS));
            }
        }
    }

    // RUNNING_STARTED의 data를 돌려준다
    private static Map<String, Object> start(RunningWebSocket socket, long room) {
        socket.send("RUNNING_START", Map.of("runningRoomId", room));
        return data(socket.await("RUNNING_STARTED"));
    }

    // from부터 POINTS_PER_BATCH개 — 북쪽으로 곧게 뛴다
    private void sendBatch(RunningWebSocket socket, int from) {
        List<Map<String, Object>> batch = new ArrayList<>();
        for (int sequence = from; sequence < from + POINTS_PER_BATCH; sequence++) {
            batch.add(point(sequence));
        }
        socket.send("RUNNING_LOCATION_UPDATE", Map.of("locations", batch));
    }

    private Map<String, Object> point(int sequence) {
        Map<String, Object> point = new HashMap<>();
        point.put("sequence", sequence);
        point.put("latitude", START_LATITUDE + sequence * METERS_PER_STEP / METERS_PER_LATITUDE_DEGREE);
        point.put("longitude", START_LONGITUDE);
        point.put("altitudeMeters", 30.0);
        point.put("accuracyMeters", 5.0);
        point.put("speedMetersPerSecond", METERS_PER_STEP / SECONDS_PER_STEP);
        point.put("headingDegrees", 0.0);
        point.put("cadenceSpm", 170);
        point.put("currentPaceSecondsPerKm", PACE_SECONDS_PER_KM);
        point.put("pauseSegment", 0);
        // recordedAt은 오프셋 없는 ISO 문자열이라야 서버가 그대로 받는다
        point.put("recordedAt", trackStartAt.plusSeconds((long) sequence * SECONDS_PER_STEP)
                .format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        return point;
    }

    // 시작 때의 거리 0 통지는 건너뛰고 좌표가 반영된 첫 통지를 돌려준다
    private static Map<String, Object> awaitMovedProgress(RunningWebSocket socket, TestUser user) {
        return awaitProgressReaching(socket, user, 1);
    }

    private static Map<String, Object> awaitProgressReaching(RunningWebSocket socket, TestUser user, int meters) {
        long deadline = System.nanoTime() + PROGRESS_TIMEOUT.toNanos();
        while (true) {
            Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IllegalStateException("%s의 %dm 이상 진행 통지를 %s 안에 받지 못했습니다"
                        .formatted(user.userId(), meters, PROGRESS_TIMEOUT));
            }
            Map<String, Object> progress = awaitProgressOf(socket, user, remaining);
            if (meters(progress) >= meters) {
                return progress;
            }
        }
    }

    private static Map<String, Object> awaitProgressOf(RunningWebSocket socket, TestUser user) {
        return awaitProgressOf(socket, user, PROGRESS_TIMEOUT);
    }

    // 그 사람의 진행 통지가 올 때까지 다른 사람 것은 흘려보낸다
    private static Map<String, Object> awaitProgressOf(RunningWebSocket socket, TestUser user, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IllegalStateException("%s의 진행 통지를 %s 안에 받지 못했습니다".formatted(user.userId(), timeout));
            }
            Map<String, Object> progress = data(socket.await("RUNNING_PROGRESS_UPDATED", remaining));
            if (user.userId().equals(progress.get("userId"))) {
                assertThat(((Number) progress.get("targetDistanceMeters")).intValue()).isEqualTo(DISTANCE);
                return progress;
            }
        }
    }

    private static int meters(Map<String, Object> progress) {
        return ((Number) progress.get("distanceMeters")).intValue();
    }

    private static Map<?, ?> playerOf(Map<String, Object> started, TestUser user) {
        return ((List<?>) started.get("players")).stream()
                .map(player -> (Map<?, ?>) player)
                .filter(player -> user.userId().equals(player.get("userId")))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("스냅샷에 참가자가 없습니다: " + user.userId()));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }
}
