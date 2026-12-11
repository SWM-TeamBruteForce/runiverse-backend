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

// 세션 러닝 일시정지 · 재개(M3 5-2) — 상대 화면의 상태 표시용이라 ack가 없고, 진행 통지(거리는 마지막 누적값)로 상대에게 간다.
// 멈춤은 RUNNING_RESUME과 처음 보는 좌표로 풀리고, 다시 보낸 좌표뿐인 배치는 멈춤을 풀지 않는다(api-spec 5-D).
// 두 사람 방은 메인 매칭으로 만들고 확정만 Kafka에 직접 넣는다(E2eTestSupport.openPairRoomOnSession)
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 러닝 일시정지 E2E 테스트")
class SessionRunningPauseE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(7);
    private static final int DISTANCE = 3000;
    private static final Duration PROGRESS_TIMEOUT = Duration.ofSeconds(10);
    // 5m × 10구간 — 2초 간격이라 초속 2.5m, 필터에 걸리지 않는다
    private static final int POINTS_PER_BATCH = 11;
    private static final int SECONDS_PER_STEP = 2;
    private static final double METERS_PER_STEP = 5.0;
    private static final double METERS_PER_LATITUDE_DEGREE = 111_320.0;
    private static final double START_LATITUDE = 37.5665;
    private static final double START_LONGITUDE = 126.9780;

    // 한 테스트 안의 모든 좌표가 같은 기준시각을 써야 간격이 어긋나지 않는다 — JUnit은 테스트마다 인스턴스를 새로 만든다
    private final LocalDateTime trackStartAt = LocalDateTime.now(APP_ZONE).minusMinutes(1);

    @Test
    @DisplayName("[같은 인스턴스] 멈추면 상대가 거리 그대로 PAUSED를 받고, 재개하면 RUNNING을 받는다 — 본인에게 ack는 없다")
    void pauseAndResumeReachPartner() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(youngheeSocket, room);
            sendBatch(youngheeSocket, 0);
            int meters = meters(awaitProgress(chulsuSocket, younghee, "RUNNING", 1));

            // when
            youngheeSocket.send("RUNNING_PAUSE", Map.of());

            // then - 상태 통지의 거리는 마지막 누적값이다
            assertThat(meters(awaitProgress(chulsuSocket, younghee, "PAUSED", 0))).isEqualTo(meters);

            // when
            youngheeSocket.send("RUNNING_RESUME", Map.of());

            // then
            assertThat(meters(awaitProgress(chulsuSocket, younghee, "RUNNING", 0))).isEqualTo(meters);
            assertThat(youngheeSocket.drainFor(Duration.ofSeconds(2)))
                    .extracting(message -> message.get("event"))
                    .doesNotContain("ERROR");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 멈춘 뒤 처음 보는 좌표가 오면 RUNNING으로 풀리고, 다시 보낸 좌표뿐이면 PAUSED 그대로다")
    void locationsAndPause() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(youngheeSocket, room);
            youngheeSocket.send("RUNNING_PAUSE", Map.of());
            awaitProgress(chulsuSocket, younghee, "PAUSED", 0);

            // when - RESUME이 유실됐어도 새 좌표가 멈춤을 푼다
            sendBatch(youngheeSocket, 0);

            // then
            awaitProgress(chulsuSocket, younghee, "RUNNING", 1);

            // when - 다시 멈춘 뒤 같은 배치를 다시 보낸다(재연결 재전송)
            youngheeSocket.send("RUNNING_PAUSE", Map.of());
            awaitProgress(chulsuSocket, younghee, "PAUSED", 0);
            sendBatch(youngheeSocket, 0);

            // then - 재전송분은 상태를 바꾸지 않는다
            assertThat(nextProgressOf(chulsuSocket, younghee).get("status")).isEqualTo("PAUSED");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 대기 입장만 한 소켓의 일시정지는 RUNNING_NOT_STARTED다")
    void waitOnlySocketCannotPause() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(20, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            youngheeSocket.send("RUNNING_WAIT", Map.of("runningRoomId", room));
            youngheeSocket.await("RUNNING_WAITING");

            // when
            youngheeSocket.send("RUNNING_PAUSE", Map.of());

            // then
            Map<String, Object> error = youngheeSocket.awaitErrorPayload();
            assertThat(error.get("code")).isEqualTo("RUNNING_NOT_STARTED");
            assertThat(error.get("sourceType")).isEqualTo("RUNNING_PAUSE");
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 세션 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션에 붙은 상대의 일시정지 · 재개가 방 채널을 건너 온다")
        void pauseCrossesInstances() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(21, 0), DISTANCE, startedMinuteAgo());

            try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocketOn(sessionDirectUrl(), chulsu.accessToken());
                 RunningWebSocket youngheeSocket =
                         connectSessionRunningWebSocketOn(secondSessionDirectUrl(), younghee.accessToken())) {
                start(chulsuSocket, room);
                start(youngheeSocket, room);
                awaitProgress(chulsuSocket, younghee, "RUNNING", 0);

                // when
                youngheeSocket.send("RUNNING_PAUSE", Map.of());

                // then
                awaitProgress(chulsuSocket, younghee, "PAUSED", 0);

                // when
                youngheeSocket.send("RUNNING_RESUME", Map.of());

                // then
                awaitProgress(chulsuSocket, younghee, "RUNNING", 0);
            }
        }
    }

    private static void start(RunningWebSocket socket, long room) {
        socket.send("RUNNING_START", Map.of("runningRoomId", room));
        socket.await("RUNNING_STARTED");
    }

    // from부터 POINTS_PER_BATCH개 — 북쪽으로 곧게 뛴다
    private void sendBatch(RunningWebSocket socket, int from) {
        List<Map<String, Object>> batch = new ArrayList<>();
        for (int sequence = from; sequence < from + POINTS_PER_BATCH; sequence++) {
            Map<String, Object> point = new HashMap<>();
            point.put("sequence", sequence);
            point.put("latitude", START_LATITUDE + sequence * METERS_PER_STEP / METERS_PER_LATITUDE_DEGREE);
            point.put("longitude", START_LONGITUDE);
            point.put("accuracyMeters", 5.0);
            point.put("currentPaceSecondsPerKm", 400);
            point.put("pauseSegment", 0);
            point.put("recordedAt", trackStartAt.plusSeconds((long) sequence * SECONDS_PER_STEP)
                    .format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
            batch.add(point);
        }
        socket.send("RUNNING_LOCATION_UPDATE", Map.of("locations", batch));
    }

    // 그 사람의 그 상태 · 그 거리 이상 통지가 올 때까지 나머지는 흘려보낸다
    private static Map<String, Object> awaitProgress(RunningWebSocket socket, TestUser user, String status, int meters) {
        long deadline = System.nanoTime() + PROGRESS_TIMEOUT.toNanos();
        while (true) {
            Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IllegalStateException("%s의 %s(%dm 이상) 통지를 %s 안에 받지 못했습니다"
                        .formatted(user.userId(), status, meters, PROGRESS_TIMEOUT));
            }
            Map<String, Object> progress = data(socket.await("RUNNING_PROGRESS_UPDATED", remaining));
            if (user.userId().equals(progress.get("userId")) && status.equals(progress.get("status"))
                    && meters(progress) >= meters) {
                return progress;
            }
        }
    }

    // 그 사람의 바로 다음 진행 통지
    private static Map<String, Object> nextProgressOf(RunningWebSocket socket, TestUser user) {
        long deadline = System.nanoTime() + PROGRESS_TIMEOUT.toNanos();
        while (true) {
            Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IllegalStateException("%s의 진행 통지를 %s 안에 받지 못했습니다"
                        .formatted(user.userId(), PROGRESS_TIMEOUT));
            }
            Map<String, Object> progress = data(socket.await("RUNNING_PROGRESS_UPDATED", remaining));
            if (user.userId().equals(progress.get("userId"))) {
                return progress;
            }
        }
    }

    private static int meters(Map<String, Object> progress) {
        return ((Number) progress.get("distanceMeters")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }
}
