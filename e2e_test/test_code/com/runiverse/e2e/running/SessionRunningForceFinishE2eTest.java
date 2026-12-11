package com.runiverse.e2e.running;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.RunningWebSocket;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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

// 세션 강제 종료(M3 예약 7-3, D-83) — 강제 종료 시각에 한 번도 시작하지 않은 참가는 노쇼로, 뛰던 사람은
// 워커가 일반 끝내기(forced=true)로 끝내고 방을 닫는다. 마지막 러너가 먼저 끝내 방이 닫혔으면 노쇼는 그 커밋 뒤 바로 끝난다.
// 혼자 달리기는 강제 종료 예약이 없어 청소기가 시작 + 6시간 뒤에 같은 정리를 한다(D-122).
// 두 사람 방은 메인 매칭으로 만들고 확정만 Kafka에 직접 넣는다(E2eTestSupport.openPairRoomOnSession)
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 강제 종료 · 혼자 달리기 청소기 E2E 테스트")
class SessionRunningForceFinishE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(13);
    private static final int DISTANCE = 3000;
    private static final Duration FINISH_TIMEOUT = Duration.ofSeconds(20);
    // 강제 종료는 시작 + 6시간이다(확정 픽스처). 확정이 Kafka를 건너고 철수가 시작 · 좌표를 보낼 시간을 둔다
    private static final Duration FORCE_FINISH_IN = Duration.ofSeconds(30);
    // 혼자 달리기 청소기 주기는 1분(running-solo-sweep.interval) — 한 주기를 놓쳐도 다음 주기까지 본다
    private static final Duration SWEEP_TIMEOUT = Duration.ofSeconds(150);
    // 5m × 60구간 = 300m · 120초 — 기록 최소 기준은 넘고 3km 목표의 80%에는 못 미친다
    private static final int POINTS = 61;
    private static final int SECONDS_PER_STEP = 2;
    private static final double METERS_PER_STEP = 5.0;
    private static final double METERS_PER_LATITUDE_DEGREE = 111_320.0;
    private static final double START_LATITUDE = 37.5665;
    private static final double START_LONGITUDE = 126.9780;

    private final LocalDateTime trackStartAt = LocalDateTime.now(APP_ZONE).minusSeconds(150);

    @Test
    @DisplayName("[같은 인스턴스] 강제 종료 시각이 되면 안 나타난 사람은 노쇼로, 뛰던 사람은 조기 종료로 끝내고 방을 FINISHED로 닫아 메인에 반영한다")
    void forceFinishClosesRoom() {
        // given - 강제 종료가 30초 뒤에 오도록 시작을 6시간 전으로 당긴다
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        OffsetDateTime startAt = OffsetDateTime.now(ZoneOffset.ofHours(9)).minusHours(6).plus(FORCE_FINISH_IN);
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startAt);

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken())) {
            start(chulsuSocket, room);
            sendBatch(chulsuSocket);

            // when - 아무도 끝내기를 보내지 않는다. 영희는 끝까지 시작하지 않는다

            // then - 기록이 남는 러너가 있어 FINISHED로 닫힌다
            assertThat(awaitRunningDb(roomStatus(room), rows -> rows.equals(List.of("FINISHED"))))
                    .as("강제 종료가 방을 닫지 않았다 — 세션 로그의 [러닝] 강제 종료 줄을 본다")
                    .containsExactly("FINISHED");
            assertThat(playerRow(room, chulsu)).isEqualTo("RUNNING_LEFT_PENALTY|EARLY_FINISH|true");
            assertThat(queryRunningDb("SELECT count(*) FROM running_records WHERE running_room_id = " + room
                    + " AND user_id = '" + chulsu.userId() + "'")).containsExactly("1");
            assertThat(playerRow(room, younghee)).isEqualTo("MATCHED_LEFT_PENALTY|NO_SHOW|true");
            // 다 끝난 것을 본 알람이 예약을 완료로 적는다
            assertThat(awaitRunningDb(pendingForceFinish(room), rows -> rows.equals(List.of("0"))))
                    .containsExactly("0");
            // 메인 — 참가 행이 끝나고 마지막 결과의 방 상태로 방이 닫힌다
            assertThat(awaitMainDb(mainRoomStatus(room), rows -> rows.equals(List.of("FINISHED"))))
                    .containsExactly("FINISHED");
            assertThat(awaitMainDb(mainPlayerState(room, younghee),
                    rows -> rows.equals(List.of("MATCHED_LEFT_PENALTY|true"))))
                    .containsExactly("MATCHED_LEFT_PENALTY|true");
            assertThat(queryMainDb(mainPlayerState(room, chulsu))).containsExactly("RUNNING_LEFT_PENALTY|true");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 마지막 러너가 끝내 방이 닫히면 안 나타난 사람은 강제 종료를 기다리지 않고 바로 노쇼로 끝난다")
    void noShowEndsRightAfterLastRunner() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken())) {
            start(chulsuSocket, room);
            sendBatch(chulsuSocket);

            // when - 철수가 끝낸다. 영희는 시작하지 않았다
            chulsuSocket.send("RUNNING_FINISH", Map.of("forced", true));
            chulsuSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);

            // then - 6시간 뒤가 아니라 그 커밋 뒤에 끝나 다음 신청이 막히지 않는다
            assertThat(awaitRunningDb(playerRowSql(room, younghee),
                    rows -> rows.equals(List.of("MATCHED_LEFT_PENALTY|NO_SHOW|true"))))
                    .containsExactly("MATCHED_LEFT_PENALTY|NO_SHOW|true");
            assertThat(roomStatusValue(room)).isEqualTo("FINISHED");
            assertThat(awaitMainDb(mainPlayerState(room, younghee),
                    rows -> rows.equals(List.of("MATCHED_LEFT_PENALTY|true"))))
                    .containsExactly("MATCHED_LEFT_PENALTY|true");
            assertThat(awaitMainDb(mainRoomStatus(room), rows -> rows.equals(List.of("FINISHED"))))
                    .containsExactly("FINISHED");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 시작 + 6시간이 지나도 뛰고 있는 혼자 달리기는 청소기가 완주로 끝내고 방을 FINISHED로 닫는다")
    void soloSweeperFinishesRunner() {
        // given - 혼자 달리기를 시작해 300m를 보낸 뒤, 시작 시각을 6시간 앞으로 당긴다
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);

        try (RunningWebSocket socket = connectSessionRunningWebSocket(runner.accessToken())) {
            start(socket, room);
            sendBatch(socket);
            agePastSweepOffset(room);

            // when - 청소기 주기(1분)를 기다린다. 아무도 끝내기를 보내지 않는다

            // then - 목표가 없는 혼자 달리기라 완주로 확정되고 기록이 남는다
            assertThat(awaitSweep(roomStatus(room), List.of("FINISHED")))
                    .as("청소기가 방을 닫지 않았다 — 세션 로그의 [러닝] 혼자 달리기 청소 줄을 본다")
                    .containsExactly("FINISHED");
            assertThat(playerRow(room, runner)).isEqualTo("COMPLETED|COMPLETED|false");
            assertThat(awaitMainDb(mainRoomStatus(room), rows -> rows.equals(List.of("FINISHED"))))
                    .containsExactly("FINISHED");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 시작하지 않은 혼자 달리기는 청소기가 제재 없는 노쇼로 끝내고 방을 CANCELLED로 닫아 다음 러닝을 풀어 준다")
    void soloSweeperEndsNoShow() {
        // given - 혼자 달리기 방만 열고 시작하지 않았다. 확정 뒤라 나갈 길이 없다
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);
        agePastSweepOffset(room);

        // when - 청소기 주기(1분)를 기다린다

        // then
        assertThat(awaitSweep(roomStatus(room), List.of("CANCELLED")))
                .as("청소기가 방을 닫지 않았다 — 세션 로그의 [러닝] 혼자 달리기 청소 줄을 본다")
                .containsExactly("CANCELLED");
        assertThat(playerRow(room, runner)).isEqualTo("MATCHED_LEFT_NO_PENALTY|NO_SHOW|false");
        assertThat(awaitMainDb(mainRoomStatus(room), rows -> rows.equals(List.of("CANCELLED"))))
                .containsExactly("CANCELLED");
    }

    // 청소기 기준(시작 + 6시간)을 넘기게 러닝 DB의 시작 시각만 당긴다 — 혼자 달리기 방은 만드는 순간이 시작이다
    private void agePastSweepOffset(long room) {
        queryRunningDb("UPDATE running_rooms SET start_at = start_at - interval '6 hours 1 minute' "
                + "WHERE running_room_id = " + room);
    }

    // 청소기 주기(1분) · 첫 주기 지연까지 덮는다 — 공용 기다리기(60초)로는 모자랄 수 있다
    private List<String> awaitSweep(String sql, List<String> expected) {
        long deadline = System.nanoTime() + SWEEP_TIMEOUT.toNanos();
        List<String> rows = queryRunningDb(sql);
        while (!rows.equals(expected) && System.nanoTime() < deadline) {
            try {
                Thread.sleep(1_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            rows = queryRunningDb(sql);
        }
        return rows;
    }

    private static void start(RunningWebSocket socket, long room) {
        socket.send("RUNNING_START", Map.of("runningRoomId", room));
        socket.await("RUNNING_STARTED");
    }

    // 북쪽으로 곧게 300m, 2초 간격
    private void sendBatch(RunningWebSocket socket) {
        List<Map<String, Object>> batch = new ArrayList<>();
        for (int sequence = 0; sequence < POINTS; sequence++) {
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

    // 상태 | 끝난 이유 | 쿨다운이 있는가
    private String playerRow(long room, TestUser user) {
        List<String> rows = queryRunningDb(playerRowSql(room, user));
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }

    private static String playerRowSql(long room, TestUser user) {
        return "SELECT status || '|' || coalesce(end_reason, '') || '|' || (cooldown_until IS NOT NULL) "
                + "FROM running_players WHERE running_room_id = " + room + " AND user_id = '" + user.userId() + "'";
    }

    private static String roomStatus(long room) {
        return "SELECT status FROM running_rooms WHERE running_room_id = " + room;
    }

    private String roomStatusValue(long room) {
        return queryRunningDb(roomStatus(room)).getFirst();
    }

    private static String pendingForceFinish(long room) {
        return "SELECT count(*) FROM scheduled_jobs WHERE job_type = 'RUNNING_FORCE_FINISH' AND target_id = '"
                + room + "' AND is_sent = false";
    }

    private static String mainRoomStatus(long room) {
        return "SELECT status FROM running_rooms WHERE running_room_id = " + room;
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
}
