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
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 세션 러닝 끝내기(M3 끝내기 6-2) — RUNNING_FINISH로 기록을 확정한다.
// 다 뛰었다고 보고 누른 종료(forced=false)가 목표에 못 미치면 RUNNING_GOAL_PENDING으로 미루고,
// 조기 종료(forced=true)는 바로 확정한다. 두 사람 매칭 방에서 목표의 80% 미만이면 페널티(쿨다운)가 붙는다.
// 마지막 러너가 끝내면 방이 닫힌다 — 기록이 하나라도 있으면 FINISHED.
// 목표 도달 자동 종료, 결과 이벤트(14-3)의 메인 반영 · 대조 수(D-131), 결과를 나르는 러닝 DB 커넥터의
// heartbeat 나이(D-134)도 여기서 본다. 콤보 보관(14-4)과 그 대조 수는 SessionRunningComboE2eTest가 본다.
// 두 사람 방은 메인 매칭으로 만들고 확정만 Kafka에 직접 넣는다(E2eTestSupport.openPairRoomOnSession)
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 러닝 끝내기 E2E 테스트")
class SessionRunningFinishE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(9);
    // 결과 반영 테스트 — 시작 시각은 18 ~ 22시만 열려 있어 날짜를 하나 더 쓴다
    private static final LocalDate RESULT_SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(10);
    private static final int DISTANCE = 3000;
    private static final Duration FINISH_TIMEOUT = Duration.ofSeconds(20);
    private static final String HEARTBEAT_AGE = "runiverse_cdc_heartbeat_age_seconds";
    // 5m × 60구간 = 300m · 120초 — 기록 최소 기준(100m · 60초, running-finish.*)은 넘고 3km 목표의 80%에는 한참 못 미친다
    private static final int POINTS_PER_BATCH = 61;
    // 기록 최소 기준에 못 미치는 트랙 — 5m × 10구간 = 50m · 20초
    private static final int SHORT_POINTS = 11;
    // 목표(3km)를 넘는 트랙 — 5m × 620구간 = 3,100m · 약 20분. 걸러지는 거리가 있어도 확정 거리가 목표에 닿게 넉넉히
    private static final int GOAL_POINTS = 621;
    // 한 배치 — 좌표 하나가 약 200바이트라 WS 메시지 한도(64KB) 안에 든다
    private static final int GOAL_BATCH = 150;
    private static final int SECONDS_PER_STEP = 2;
    private static final double METERS_PER_STEP = 5.0;
    private static final double METERS_PER_LATITUDE_DEGREE = 111_320.0;
    private static final double START_LATITUDE = 37.5665;
    private static final double START_LONGITUDE = 126.9780;

    // 방 시작(1분 전) 뒤 · 지금 앞에 좌표가 놓이게 한다 — JUnit은 테스트마다 인스턴스를 새로 만든다
    private final LocalDateTime trackStartAt = LocalDateTime.now(APP_ZONE).minusSeconds(150);

    @Test
    @DisplayName("[같은 인스턴스] 목표 미달이면 forced=false는 남은 거리로 미루고, forced=true는 조기 종료로 확정해 페널티 · 기록을 남기고 상대에게 FINISHED를 알린다")
    void shortFinishIsDeferredThenForced() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(youngheeSocket, room);
            sendBatch(chulsuSocket);

            // when - 다 뛰었다고 누른다
            chulsuSocket.send("RUNNING_FINISH", Map.of("forced", false));

            // then - 확정하지 않고 남은 거리를 알린다
            Map<String, Object> pending = data(chulsuSocket.await("RUNNING_GOAL_PENDING", FINISH_TIMEOUT));
            assertThat(((Number) pending.get("remainingMeters")).intValue()).isPositive().isLessThanOrEqualTo(DISTANCE);
            assertThat(playerRow(room, chulsu)).isEqualTo("RUNNING||false");

            // when - 그래도 끝낸다
            chulsuSocket.send("RUNNING_FINISH", Map.of("forced", true));

            // then - ack는 빈 data다(내 결과는 M4 계약 변경 때 싣는다)
            assertThat(data(chulsuSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT))).isEmpty();
            awaitProgressStatus(youngheeSocket, chulsu, "FINISHED");
            // 두 사람 매칭 방의 80% 미만 종료 — 페널티 이탈, 쿨다운이 붙는다
            assertThat(playerRow(room, chulsu)).isEqualTo("RUNNING_LEFT_PENALTY|EARLY_FINISH|true");
            assertThat(recordRows(room, chulsu)).isEqualTo(List.of("1|true"));
            // 영희가 아직 달린다 — 방은 열려 있다
            assertThat(roomStatus(room)).isEqualTo("STARTED");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 끝낸 뒤 다시 보내면 ack만 다시 받고 기록은 하나로 남는다")
    void repeatedFinishIsAcknowledgedOnce() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken())) {
            start(chulsuSocket, room);
            sendBatch(chulsuSocket);
            chulsuSocket.send("RUNNING_FINISH", Map.of("forced", true));
            chulsuSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);

            // when - 응답을 못 받았다고 보고 다시 보낸다
            chulsuSocket.send("RUNNING_FINISH", Map.of("forced", true));

            // then
            assertThat(data(chulsuSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT))).isEmpty();
            assertThat(recordRows(room, chulsu)).isEqualTo(List.of("1|true"));
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 마지막 러너가 끝내면 방이 FINISHED로 닫힌다")
    void lastRunnerClosesRoom() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(20, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(youngheeSocket, room);
            sendBatch(chulsuSocket);
            sendBatch(youngheeSocket);
            chulsuSocket.send("RUNNING_FINISH", Map.of("forced", true));
            chulsuSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
            assertThat(roomStatus(room)).isEqualTo("STARTED");

            // when
            youngheeSocket.send("RUNNING_FINISH", Map.of("forced", true));

            // then
            youngheeSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
            assertThat(queryRunningDb("SELECT status || '|' || (close_at IS NOT NULL) FROM running_rooms "
                    + "WHERE running_room_id = " + room)).isEqualTo(List.of("FINISHED|true"));
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 혼자 달리기는 목표가 없어 끝내면 완주로 확정되고 방이 닫힌다")
    void soloFinishCompletes() {
        // given
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);

        try (RunningWebSocket socket = connectSessionRunningWebSocket(runner.accessToken())) {
            start(socket, room);
            sendBatch(socket);

            // when
            socket.send("RUNNING_FINISH", Map.of("forced", false));

            // then
            socket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
            assertThat(playerRow(room, runner)).isEqualTo("COMPLETED|COMPLETED|false");
            assertThat(recordRows(room, runner)).isEqualTo(List.of("1|true"));
            assertThat(roomStatus(room)).isEqualTo("FINISHED");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 끝낸 기록이 메인에 반영되면 대조 창의 기록 · 조각 · 구간 수가 러닝 DB와 메인 사본에서 같다")
    void reconcileCountsMatchAfterFinish() {
        // given - E2E는 대조 유예를 0초, 주기를 1초로 둔다(compose, D-131)
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);
        double before = sessionMetric(RECONCILE_COUNT, Map.of("kind", "records"));

        try (RunningWebSocket socket = connectSessionRunningWebSocket(runner.accessToken())) {
            start(socket, room);
            sendBatch(socket);

            // when
            socket.send("RUNNING_FINISH", Map.of("forced", false));
            socket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
        }

        // then - 세션이 먼저 센 뒤 결과가 반영되면 메인이 따라온다. 둘 다 1초마다 세므로 같아질 때까지 기다린다
        assertThat(awaitMetricAbove(() -> sessionMetric(RECONCILE_COUNT, Map.of("kind", "records")), before))
                .isGreaterThan(before);
        for (String kind : List.of("records", "segments", "splits")) {
            assertThat(awaitReconciled(kind)).as(() -> reconcileMismatch(kind)).isTrue();
        }
    }

    @Test
    @DisplayName("세션은 러닝 DB 커넥터 heartbeat 나이를 게이지로 낸다 — 커넥터가 돌면 3분보다 작다")
    void sessionExposesRunningConnectorHeartbeatAge() {
        // when - 러닝 DB 커넥터는 E2E에서 10초마다 러닝 DB cdc_heartbeats에 쓰고, 세션은 1초마다 잰다(D-134)
        double age = awaitSessionHeartbeatAge();

        // then - 알람(≥ 180초)이 울리지 않는 값이다
        assertThat(age).isFinite().isBetween(0.0, 180.0);
    }

    @Test
    @DisplayName("[같은 인스턴스] 기록 최소 기준에 못 미치면 기록 없이 끝나고 방은 CANCELLED로 닫힌다")
    void finishWithoutRecordCancelsRoom() {
        // given
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);

        try (RunningWebSocket socket = connectSessionRunningWebSocket(runner.accessToken())) {
            start(socket, room);
            sendBatch(socket, SHORT_POINTS);

            // when
            socket.send("RUNNING_FINISH", Map.of("forced", true));

            // then - 상태는 확정하고 기록만 남기지 않는다
            socket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
            assertThat(playerRow(room, runner)).isEqualTo("COMPLETED|COMPLETED|false");
            assertThat(queryRunningDb("SELECT count(*) FROM running_records WHERE running_room_id = " + room))
                    .isEqualTo(List.of("0"));
            assertThat(roomStatus(room)).isEqualTo("CANCELLED");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 끝낸 결과가 아웃박스 → CDC로 메인에 반영된다 — 참가 상태 · 쿨다운 · 같은 번호의 기록 사본, 마지막 결과로 방이 닫힌다")
    void resultReachesMain() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, RESULT_SLOT_DATE.atTime(18, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(youngheeSocket, room);
            sendBatch(chulsuSocket);

            // when - 철수가 조기 종료한다
            chulsuSocket.send("RUNNING_FINISH", Map.of("forced", true));
            chulsuSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);

            // then - 메인 참가 행이 페널티 이탈로 끝나고, 기록은 러닝 DB와 같은 번호 · 거리 · 구간 수로 들어간다
            assertThat(awaitMainDb(mainPlayerState(room, chulsu), rows -> rows.equals(List.of("RUNNING_LEFT_PENALTY|true"))))
                    .as("결과가 메인에 반영되지 않았다 — 메인 보관 표(inbox_archived_events)에 거절 까닭이 있는지 본다")
                    .containsExactly("RUNNING_LEFT_PENALTY|true");
            assertThat(queryMainDb(recordSummary(room, chulsu))).isEqualTo(queryRunningDb(recordSummary(room, chulsu)));
            // 쿨다운은 세션이 정한 절대 시각으로 메인 매칭 Redis에 걸린다
            assertThat(Long.parseLong(mainRedisCommand("PTTL", "match:cooldown:" + chulsu.userId()).trim())).isPositive();

            // when - 영희가 마지막으로 끝낸다
            youngheeSocket.send("RUNNING_FINISH", Map.of("forced", true));
            youngheeSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);

            // then - 방은 그 결과에 실린 상태로 닫힌다
            assertThat(awaitMainDb("SELECT status FROM running_rooms WHERE running_room_id = " + room,
                    rows -> rows.equals(List.of("FINISHED")))).containsExactly("FINISHED");
            assertThat(queryMainDb(mainPlayerState(room, younghee))).containsExactly("RUNNING_LEFT_PENALTY|true");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 좌표만 보내도 확정 거리가 목표에 닿으면 서버가 GOAL_REACHED로 끝내고 RUNNING_FINISHED를 보낸다")
    void goalReachedFinishesWithoutRequest() {
        // given - 약 20분 분량 트랙이라 방 시작을 30분 전으로 둔다
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, RESULT_SLOT_DATE.atTime(19, 0), DISTANCE,
                OffsetDateTime.now(ZoneOffset.ofHours(9)).minusMinutes(30));

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(youngheeSocket, room);

            // when - 3km를 넘는 트랙을 메시지 한도(64KB) 안의 배치로 나눠 보낸다. RUNNING_FINISH는 보내지 않는다
            LocalDateTime goalTrackStartAt = LocalDateTime.now(APP_ZONE).minusMinutes(25);
            for (int from = 0; from < GOAL_POINTS; from += GOAL_BATCH) {
                sendBatch(chulsuSocket, goalTrackStartAt, from, Math.min(from + GOAL_BATCH, GOAL_POINTS));
            }

            // then - 목표를 넘은 배치의 응답으로 끝났다고 받고, 상대도 FINISHED를 본다
            chulsuSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
            awaitProgressStatus(youngheeSocket, chulsu, "FINISHED");
            assertThat(playerRow(room, chulsu)).isEqualTo("COMPLETED|GOAL_REACHED|false");
            assertThat(recordRows(room, chulsu)).isEqualTo(List.of("1|true"));
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 세션 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션에 붙은 상대도 FINISHED를 받는다")
        void finishedCrossesInstances() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(21, 0), DISTANCE, startedMinuteAgo());

            try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocketOn(sessionDirectUrl(), chulsu.accessToken());
                 RunningWebSocket youngheeSocket =
                         connectSessionRunningWebSocketOn(secondSessionDirectUrl(), younghee.accessToken())) {
                start(chulsuSocket, room);
                start(youngheeSocket, room);
                sendBatch(youngheeSocket);

                // when
                youngheeSocket.send("RUNNING_FINISH", Map.of("forced", true));

                // then - 확정은 영희 쪽 인스턴스에서 나고 방 채널을 건너 철수에게 온다
                youngheeSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
                awaitProgressStatus(chulsuSocket, younghee, "FINISHED");
            }
        }
    }

    private static void start(RunningWebSocket socket, long room) {
        socket.send("RUNNING_START", Map.of("runningRoomId", room));
        socket.await("RUNNING_STARTED");
    }

    // 북쪽으로 곧게 300m — 한 연결의 메시지는 차례로 처리되어 뒤이은 RUNNING_FINISH가 이 좌표를 본다
    private void sendBatch(RunningWebSocket socket) {
        sendBatch(socket, POINTS_PER_BATCH);
    }

    private void sendBatch(RunningWebSocket socket, int points) {
        sendBatch(socket, trackStartAt, 0, points);
    }

    // [from, to) 순번 — 북쪽으로 5m씩, 2초 간격
    private void sendBatch(RunningWebSocket socket, LocalDateTime startAt, int from, int to) {
        List<Map<String, Object>> batch = new ArrayList<>();
        for (int sequence = from; sequence < to; sequence++) {
            Map<String, Object> point = new HashMap<>();
            point.put("sequence", sequence);
            point.put("latitude", START_LATITUDE + sequence * METERS_PER_STEP / METERS_PER_LATITUDE_DEGREE);
            point.put("longitude", START_LONGITUDE);
            point.put("accuracyMeters", 5.0);
            point.put("currentPaceSecondsPerKm", 400);
            point.put("pauseSegment", 0);
            point.put("recordedAt", startAt.plusSeconds((long) sequence * SECONDS_PER_STEP)
                    .format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
            batch.add(point);
        }
        socket.send("RUNNING_LOCATION_UPDATE", Map.of("locations", batch));
    }

    // 상태 | 끝난 이유 | 쿨다운이 있는가
    private String playerRow(long room, TestUser user) {
        List<String> rows = queryRunningDb("SELECT status || '|' || coalesce(end_reason, '') || '|' "
                + "|| (cooldown_until IS NOT NULL) FROM running_players WHERE running_room_id = " + room
                + " AND user_id = '" + user.userId() + "'");
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }

    // 기록 수 | 원본 트랙 key가 있는가 — psql은 이어 붙인 불리언을 true/false로 쓴다
    private List<String> recordRows(long room, TestUser user) {
        return queryRunningDb("SELECT count(*) || '|' || bool_and(gps_track_key <> '') FROM running_records "
                + "WHERE running_room_id = " + room + " AND user_id = '" + user.userId() + "'");
    }

    // 메인 참가 행은 방 번호가 없다 — 방 · 사용자의 참가 번호를 세션 표(running_room_sessions)로 찾는다
    private static String mainPlayerState(long room, TestUser user) {
        return """
                SELECT player.status || '|' || (player.deleted_at IS NOT NULL)
                FROM running_players player
                JOIN running_room_sessions session ON session.running_player_id = player.running_player_id
                WHERE session.running_room_id = %d AND session.user_id = '%s'
                """.formatted(room, user.userId());
    }

    // 기록 번호 · 거리 · 구간 수 — 메인 사본과 러닝 DB 정본에 같은 SQL을 돌린다(두 DB의 표 모양이 같다)
    private static String recordSummary(long room, TestUser user) {
        return """
                SELECT record.running_record_id || '|' || record.total_distance || '|' || count(split.*)
                FROM running_records record
                JOIN running_segments segment ON segment.running_record_id = record.running_record_id
                JOIN running_splits split ON split.running_segment_id = segment.running_segment_id
                WHERE record.running_room_id = %d AND record.user_id = '%s'
                GROUP BY record.running_record_id, record.total_distance
                """.formatted(room, user.userId());
    }

    private String roomStatus(long room) {
        return queryRunningDb("SELECT status FROM running_rooms WHERE running_room_id = " + room).getFirst();
    }

    private static void awaitProgressStatus(RunningWebSocket socket, TestUser user, String status) {
        long deadline = System.nanoTime() + FINISH_TIMEOUT.toNanos();
        while (true) {
            Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IllegalStateException("%s의 %s 통지를 받지 못했습니다".formatted(user.userId(), status));
            }
            Map<String, Object> progress = data(socket.await("RUNNING_PROGRESS_UPDATED", remaining));
            if (user.userId().equals(progress.get("userId")) && status.equals(progress.get("status"))) {
                return;
            }
        }
    }

    // 첫 재기 전에는 NaN, 커넥터가 첫 heartbeat를 쓰기 전에는 +Inf라 값이 나올 때까지 기다린다
    private static double awaitSessionHeartbeatAge() {
        long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        double age = sessionMetric(HEARTBEAT_AGE, Map.of());
        while (!(age >= 0 && age < 180) && System.nanoTime() < deadline) {
            try {
                Thread.sleep(1_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("heartbeat 나이를 기다리다 중단됨", e);
            }
            age = sessionMetric(HEARTBEAT_AGE, Map.of());
        }
        return age;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }
}
