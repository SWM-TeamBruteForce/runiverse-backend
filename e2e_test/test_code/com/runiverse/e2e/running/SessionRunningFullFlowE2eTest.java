package com.runiverse.e2e.running;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.RunningWebSocket;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

// 세션을 거친 전체 흐름(M3 나가는 조건, D-116) — 다른 세션 E2E는 확정을 Kafka에 직접 넣지만 여기서는 처음부터 끝까지 진짜 길로 간다.
// 메인 매칭 → 메인 모집 마감(밀린 예약 다시 돌리기, D-128) → 방 확정 아웃박스 → 메인 커넥터 CDC → 세션 확정 · 예약 →
// 대기 입장 · 곧 시작 · 시작 · 콤보 · 끝내기 → 결과 · 방 콤보 아웃박스 → 러닝 DB 커넥터 CDC → 메인 사본 반영 →
// 6-1 · 6-2 · 7-1 → 세션 기록에 기록 카드(9-1 · 9-2). CDC 끝-끝 지연 지표와 대조 수(I5)도 본다.
// 마감이 돌게 하려고 메인 방의 시작 시각을 곧으로 당기고 마감 예약만 기준(5분)보다 앞으로 돌린다. 메인이 만들 때 건
// 곧 시작 · 시작 · 강제 종료 예약은 마감이 거둔다(D-135) — 남으면 옛 엔진이 세션 방을 시작하거나 노쇼로 닫는다.
// 끝내기는 짧은 트랙의 조기 종료라 두 사람 모두 페널티 이탈이다(목표 3 km의 80% 미만)
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 전체 흐름(매칭 → CDC → 세션 러닝 → CDC → 결과 · 기록 카드) E2E 테스트")
class SessionRunningFullFlowE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(17);
    private static final int DISTANCE = 3000;
    // 시작까지 — 마감(1초 주기) · 메인 커넥터 CDC · 세션 확정 · 두 사람 대기 입장이 곧 시작(시작 10초 전)보다 먼저 끝나야 한다
    private static final int STARTS_IN_SECONDS = 45;
    private static final Duration READY_TIMEOUT = Duration.ofSeconds(60);
    private static final long READY_OFFSET_MS = 10_000;
    private static final Duration FINISH_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration COMBO_TIMEOUT = Duration.ofSeconds(10);
    // 콤보 한 번 = running-combo.tick(10초). 함께 움직였다고 확인된 시각이 그만큼 벌어져야 1이 된다
    private static final Duration ONE_TICK = Duration.ofSeconds(11);
    // 시작 기준선과 첫 배치 사이 — 이 동안 시작 판정의 콤보 통지(빈 목록)를 흘려보낸다
    private static final Duration BEFORE_FIRST_BATCH = Duration.ofSeconds(2);
    // 5m × 10구간 — 두 사람이 같은 길을 같은 간격으로 뛴다. 세 배치(33점)면 160m · 64초로 기록 최소 기준을 넘는다
    private static final int POINTS_PER_BATCH = 11;
    private static final int SECONDS_PER_STEP = 2;
    private static final double METERS_PER_STEP = 5.0;
    private static final double METERS_PER_LATITUDE_DEGREE = 111_320.0;
    private static final double START_LATITUDE = 37.5665;
    private static final double START_LONGITUDE = 126.9780;
    private static final int SMALL_IMAGE_BYTES = 2048;
    private static final int THUMBNAIL_BYTES = 512;
    // 초까지 — 메인 사본 시각은 계약을 거쳐 초 단위라 정본과 글자 그대로 견주려면 좌표 시각도 초에 맞춘다
    private static final String SECONDS_FORMAT = "'YYYY-MM-DD\"T\"HH24:MI:SS'";
    private static final String ROOM_CONFIRMED_LAG = "runiverse_running_room_confirmed_lag_seconds_count";
    private static final String REPLICA_LAG = "runiverse_running_replica_lag_seconds_count";

    // 좌표는 지난 시각이다 — 시작 시각 뒤 · 지금 앞에 64초를 놓으려면 그만큼 실제로 기다려야 한다. 세션은 좌표 시각을 방 시작과
    // 견주지 않는다(다른 세션 E2E와 같다). JUnit은 테스트마다 인스턴스를 새로 만든다
    private final LocalDateTime trackStartAt = LocalDateTime.now(APP_ZONE).minusMinutes(3).truncatedTo(ChronoUnit.SECONDS);

    @Test
    @DisplayName("매칭한 두 사람이 메인 마감 → CDC → 세션에서 대기 · 시작 · 콤보 · 끝내기를 마치면 결과 · 콤보가 CDC로 메인에 남아 6-1 · 6-2 · 7-1에 보이고 그 기록으로 카드를 만든다")
    void matchToRecordCardThroughBothConnectors() {
        // given - 지연 카운터와 대조 게이지는 앞선 테스트 몫이 있어 기준값을 잡는다
        double confirmedLagBefore = sessionMetric(ROOM_CONFIRMED_LAG, Map.of("result", "success"));
        double resultLagBefore = mainMetric(REPLICA_LAG, Map.of("event", "participant_result", "result", "success"));
        double combosLagBefore = mainMetric(REPLICA_LAG, Map.of("event", "room_combos", "result", "success"));
        double combosBefore = sessionMetric(RECONCILE_COUNT, Map.of("kind", "combos"));
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = applyMatch(chulsu, SLOT_DATE.atTime(18, 0), DISTANCE);
        assertThat(applyMatch(younghee, SLOT_DATE.atTime(18, 0), DISTANCE)).isEqualTo(room);

        // when - 시작을 곧으로 당기고, 타이머가 놓친 것처럼 마감 예약만 기준보다 앞으로 돌린다.
        // 한 트랜잭션이다 — 마감이 먼저 돌면 옛 시작 시각이 확정에 실린다. 두 신청 뒤에 당긴다(같은 시작 시각의 방을 찾는다)
        executeMainDb("""
                BEGIN;
                UPDATE running_rooms
                   SET start_at = date_trunc('second', now() AT TIME ZONE 'Asia/Seoul') + interval '%d seconds'
                 WHERE running_room_id = %d AND status = 'MATCHING';
                UPDATE scheduled_jobs SET execute_at = (now() AT TIME ZONE 'Asia/Seoul') - interval '10 minutes'
                 WHERE job_type = 'MATCH_CLOSE' AND target_id = '%d' AND is_sent = false;
                COMMIT;
                """.formatted(STARTS_IN_SECONDS, room, room));
        String startAt = queryMainDb("SELECT to_char(start_at, " + SECONDS_FORMAT + ") FROM running_rooms "
                + "WHERE running_room_id = " + room).getFirst().trim();
        LocalDateTime start = LocalDateTime.parse(startAt);
        assertThat(start).as("메인 방의 시작 시각을 당기지 못했다 — 방이 MATCHING이 아니었다")
                .isBefore(LocalDateTime.now(APP_ZONE).plusSeconds(STARTS_IN_SECONDS + 5));

        // then - 메인이 마감하며 확정을 아웃박스에 쓴다 — 이 행은 SESSION 갈래에서만 생긴다(LEGACY는 만들 때 건 예약을 그대로 쓴다)
        assertThat(awaitMainDb("SELECT status FROM running_rooms WHERE running_room_id = " + room,
                rows -> rows.equals(List.of("MATCHED"))))
                .as("메인이 마감하지 않았다 — MATCH_CLOSE 예약의 is_sent · failed_attempts를 본다")
                .containsExactly("MATCHED");
        assertThat(queryMainDb("SELECT is_sent || '|' || failed_attempts FROM scheduled_jobs "
                + "WHERE job_type = 'MATCH_CLOSE' AND target_id = '" + room + "'")).containsExactly("true|0");
        assertThat(queryMainDb("SELECT payload->>'start_at' || '|' || jsonb_array_length(payload->'players') "
                + "FROM outbox_events WHERE topic = 'test.running-room.confirmed' AND aggregate_id = '" + room + "'"))
                .containsExactly(startAt + "+09:00|2");
        // 만들 때 건 옛 엔진 예약은 마감이 거뒀다(D-135) — 슬롯 시각(17일 뒤)보다 먼저 실행됨으로 적혀 돌지 않는다.
        // 진짜로 돌았다면 적힌 시각이 예약 시각보다 늦다
        assertThat(queryMainDb("SELECT job_type || '|' || is_sent || '|' || (sent_at < execute_at) FROM scheduled_jobs WHERE target_id = '" + room
                + "' AND job_type IN ('RUNNING_READY', 'RUNNING_START', 'RUNNING_FORCE_FINISH') ORDER BY job_type"))
                .containsExactly("RUNNING_FORCE_FINISH|true|true", "RUNNING_READY|true|true", "RUNNING_START|true|true");

        // then - 메인 커넥터 CDC로 세션에 닿아 같은 시각으로 확정되고 세 예약이 걸린다
        assertThat(awaitRunningDb("SELECT count(*) FROM running_players WHERE running_room_id = " + room,
                rows -> rows.equals(List.of("2"))))
                .as(() -> "방 확정이 세션에 닿지 않았다 — 러닝 DB 보관 표: " + queryRunningDb(
                        "SELECT error FROM inbox_archived_events WHERE message_key = '" + room + "'"))
                .containsExactly("2");
        assertThat(queryRunningDb("SELECT to_char(start_at, " + SECONDS_FORMAT + ") || '|' || to_char(matching_closed_at, "
                + SECONDS_FORMAT + ") || '|' || to_char(force_finish_at, " + SECONDS_FORMAT + ") "
                + "FROM running_rooms WHERE running_room_id = " + room))
                .containsExactly(String.join("|", startAt, seconds(start.minusMinutes(10)), seconds(start.plusHours(6))));
        assertThat(queryRunningDb("SELECT job_type || '|' || to_char(execute_at, " + SECONDS_FORMAT + ") "
                + "FROM scheduled_jobs WHERE target_id = '" + room + "' ORDER BY job_type"))
                .containsExactly("RUNNING_FORCE_FINISH|" + seconds(start.plusHours(6)),
                        "RUNNING_READY|" + seconds(start.minusSeconds(10)), "RUNNING_START|" + startAt);

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            // when - 두 사람이 대기 입장한다
            Map<String, Object> waiting = waitOn(chulsuSocket, room);
            waitOn(youngheeSocket, room);

            // then - 곧 시작 예약이 아직 돌지 않았어야 통지를 받는다 — 확정이 늦게 닿았으면 여기서 그 까닭으로 실패한다
            assertThat(LocalDateTime.parse((String) waiting.get("scheduledStartAt"))).isEqualTo(start);
            assertThat(queryRunningDb("SELECT is_sent FROM scheduled_jobs WHERE job_type = 'RUNNING_READY' "
                    + "AND target_id = '" + room + "'"))
                    .as("확정이 곧 시작 시각보다 늦게 세션에 닿았다 — STARTS_IN_SECONDS를 늘리거나 CDC 지연을 본다")
                    .containsExactly("f");
            assertReady(chulsuSocket, room, start);
            assertReady(youngheeSocket, room, start);

            // when - 시작 예약이 방을 STARTED로 올린 뒤 각자 시작하고, 함께 뛰어 콤보 1을 쌓는다.
            // 세션 시계로 시작 시각이 지났다는 뜻이라 RUNNING_START가 거절되지 않는다
            assertThat(awaitRunningDb("SELECT status FROM running_rooms WHERE running_room_id = " + room,
                    rows -> rows.equals(List.of("STARTED")))).containsExactly("STARTED");
            start(chulsuSocket, room);
            start(youngheeSocket, room);
            drainStart(chulsuSocket, youngheeSocket);
            // 메인 방은 MATCHED로 남지만 시작 시각이 지나 뛰는 중으로 답한다(D-136) — READY면 앱이 러닝으로 돌아가지 못한다
            assertThat(get("/users/me/status", chulsu.accessToken()).text("status")).isEqualTo("RUNNING");
            sendInTurn(chulsuSocket, youngheeSocket, 0);
            awaitComboPeer(chulsuSocket, younghee, peer -> true);
            sleep(ONE_TICK);
            sendInTurn(chulsuSocket, youngheeSocket, POINTS_PER_BATCH);
            awaitComboPeer(chulsuSocket, younghee, peer -> count(peer) >= 1);
            sendInTurn(chulsuSocket, youngheeSocket, POINTS_PER_BATCH * 2);

            // when - 둘 다 조기 종료한다. 마지막 러너가 끝내 방이 닫힌다
            chulsuSocket.send("RUNNING_FINISH", Map.of("forced", true));
            chulsuSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
            // 철수 결과가 메인에 오면 6-1은 철수 완주 · 영희 달리는 중이고, 아직 뛰는 영희도 403이 아니다(D-92 · D-136)
            assertThat(awaitMainDb(mainPlayerState(room, chulsu), rows -> rows.equals(List.of("RUNNING_LEFT_PENALTY|true"))))
                    .containsExactly("RUNNING_LEFT_PENALTY|true");
            Response midway = get("/running-rooms/" + room + "/results", younghee.accessToken());
            assertThat(midway.status()).isEqualTo(200);
            assertThat(midway.objects("players"))
                    .extracting(player -> player.get("userId") + "|" + player.get("status"))
                    .containsExactlyInAnyOrder(chulsu.userId() + "|COMPLETED", younghee.userId() + "|RUNNING");
            assertThat(get("/running-rooms/" + room + "/split-results", younghee.accessToken()).status()).isEqualTo(200);
            youngheeSocket.send("RUNNING_FINISH", Map.of("forced", true));
            youngheeSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
        }

        // then - 러닝 DB에 정본이 남고 결과 두 건 · 방 콤보 한 건을 아웃박스에 쓴다
        assertThat(awaitRunningDb("SELECT status FROM running_rooms WHERE running_room_id = " + room,
                rows -> rows.equals(List.of("FINISHED")))).containsExactly("FINISHED");
        assertThat(queryRunningDb("SELECT count(*) || '|' || bool_and(running_record_id >= 1000000) FROM running_records "
                + "WHERE running_room_id = " + room)).containsExactly("2|true");
        List<String> archived = awaitRunningDb(combosOf(room), rows -> !rows.isEmpty());
        assertThat(archived).singleElement().satisfies(row -> assertThat(row).startsWith("1|true|"));
        assertThat(queryRunningDb("SELECT payload->>'event_type' FROM outbox_events WHERE topic = 'test.running-room.result' "
                + "AND aggregate_id = '" + room + "' ORDER BY 1"))
                .containsExactly("PARTICIPANT_RESULT", "PARTICIPANT_RESULT", "ROOM_COMBOS");

        // then - 러닝 DB 커넥터 CDC로 메인 사본에 같은 값이 남는다. 방은 마지막 결과가 닫는다
        assertThat(awaitMainDb("SELECT status FROM running_rooms WHERE running_room_id = " + room,
                rows -> rows.equals(List.of("FINISHED"))))
                .as(() -> "결과가 메인에 반영되지 않았다 — 메인 보관 표: " + mainArchived(room))
                .containsExactly("FINISHED");
        for (TestUser user : List.of(chulsu, younghee)) {
            assertThat(queryMainDb(mainPlayerState(room, user))).containsExactly("RUNNING_LEFT_PENALTY|true");
            assertThat(queryMainDb(recordSummary(room, user))).isEqualTo(queryRunningDb(recordSummary(room, user)));
            // 쿨다운은 세션이 정한 절대 시각으로 메인 매칭 Redis에 걸린다
            assertThat(Long.parseLong(mainRedisCommand("PTTL", "match:cooldown:" + user.userId()).trim())).isPositive();
        }
        assertThat(awaitMainDb(combosOf(room), rows -> !rows.isEmpty()))
                .as(() -> "콤보가 메인에 반영되지 않았다 — 메인 보관 표: " + mainArchived(room))
                .isEqualTo(archived);
        assertThat(mainArchived(room)).isEmpty();

        // then - 6-1 결과 요약은 사본으로 낸다 — 수치는 러닝 DB 정본과 같다
        Response results = get("/running-rooms/" + room + "/results", chulsu.accessToken());
        assertThat(results.status()).isEqualTo(200);
        List<LocalDateTime> period = recordPeriod(room, chulsu);
        assertThat(LocalDateTime.parse(results.text("startedAt"))).isEqualTo(period.get(0));
        assertThat(LocalDateTime.parse(results.text("finishedAt"))).isEqualTo(period.get(1));
        assertThat(results.objects("players")).extracting(player -> (String) player.get("userId"))
                .containsExactlyInAnyOrder(chulsu.userId(), younghee.userId());
        for (Map<String, Object> player : results.objects("players")) {
            TestUser user = chulsu.userId().equals(player.get("userId")) ? chulsu : younghee;
            assertThat(player)
                    .containsEntry("status", "COMPLETED")
                    .containsEntry("isMe", user == chulsu)
                    .containsEntry("nickname", user.nickname());
            assertThat(player.get("totalDistanceMeters") + "|" + player.get("totalDurationSeconds") + "|"
                    + player.get("averagePaceSecondsPerKm")).isEqualTo(recordNumbers(room, user));
        }

        // then - 6-2 구간 결과 — 철수가 나오는 구간 수가 러닝 DB의 철수 구간 수와 같다
        // (총 거리는 마지막 10m 경계에서 끊은 값이라 기록 거리와 견주지 않는다)
        Response splits = get("/running-rooms/" + room + "/split-results", chulsu.accessToken());
        assertThat(splits.status()).isEqualTo(200);
        assertThat(splits.number("splitDistanceMeters")).isEqualTo(10);
        assertThat(splits.objects("splits").stream().filter(split -> playersOf(split).stream()
                .anyMatch(player -> chulsu.userId().equals(player.get("userId")))).count())
                .isEqualTo(Long.parseLong(splitCount(room, chulsu)));

        // then - 7-1 기록 목록에 세션이 매긴 번호로 한 건 — 날짜는 좌표 시각이라 DB에서 읽는다(자정 근처)
        long recordId = Long.parseLong(queryMainDb("SELECT running_record_id FROM running_records WHERE running_room_id = "
                + room + " AND user_id = '" + chulsu.userId() + "'").getFirst().trim());
        assertThat(recordId).isGreaterThanOrEqualTo(1_000_000L);
        String day = queryMainDb("SELECT start_at::date FROM running_records WHERE running_record_id = " + recordId)
                .getFirst().trim();
        Map<String, Object> listed = singleRecordOn(chulsu, day);
        assertThat(((Number) listed.get("runningRecordId")).longValue()).isEqualTo(recordId);
        assertThat(((Number) listed.get("runningRoomId")).longValue()).isEqualTo(room);
        assertThat(listed).containsEntry("type", "MATCH").containsEntry("playerCount", 2);
        assertThat(listed.get("recordCard")).isNull();

        // when - 세션에서 온 기록으로 기록 카드를 만든다(9-1 → S3 업로드 → 9-2)
        Response draft = post("/record-cards", draftRequest(recordId), chulsu.accessToken());
        assertThat(draft.status()).isEqualTo(200);
        Map<String, Object> upload = draft.objects("uploads").getFirst();
        assertThat(upload.get("uploadType")).isEqualTo("SINGLE");
        String imageKey = (String) upload.get("imageKey");
        assertThat(imageKey).startsWith("record-cards/" + chulsu.userId() + "/");
        uploadRecordCardImage(imageKey, "image/jpeg", SMALL_IMAGE_BYTES);
        uploadRecordCardImage(thumbnailKeyOf(imageKey), "image/jpeg", THUMBNAIL_BYTES);
        Response completed = post("/record-cards/drafts/" + draft.text("recordCardDraftId") + "/complete", Map.of(),
                chulsu.accessToken());

        // then - 카드는 그 기록에 붙고, 음악 요청의 기록 요약은 메인 사본 값 그대로다. 7-1에도 카드가 보인다
        assertThat(completed.status()).isEqualTo(201);
        String recordCardId = completed.text("recordCardId");
        assertThat(queryMainDb("SELECT running_record_id || '|' || user_id || '|' || base_music_status FROM record_cards "
                + "WHERE record_card_id = '" + recordCardId + "'"))
                .containsExactly(recordId + "|" + chulsu.userId() + "|GENERATING");
        assertThat(queryMainDb("""
                SELECT (s->>'total_distance')::int = r.total_distance, (s->>'total_duration')::int = r.total_duration,
                       (s->>'avg_pace')::int = r.avg_pace
                FROM outbox_events o, jsonb_extract_path(o.payload, 'running_summary') AS s, running_records r
                WHERE o.aggregate_id = '%s' AND r.running_record_id = %d
                """.formatted(recordCardId, recordId))).containsExactly("t|t|t");
        @SuppressWarnings("unchecked")
        Map<String, Object> card = (Map<String, Object>) singleRecordOn(chulsu, day).get("recordCard");
        assertThat(card).containsEntry("recordCardId", recordCardId);

        // then - CDC 끝-끝 지연을 두 방향 모두 쟀다(D-101 · D-129) — 세션 방 확정 받기, 메인 결과 · 콤보 반영
        assertThat(awaitMetricAbove(() -> sessionMetric(ROOM_CONFIRMED_LAG, Map.of("result", "success")),
                confirmedLagBefore)).isGreaterThan(confirmedLagBefore);
        // 결과는 두 사람 몫 두 건이다
        assertThat(awaitMetricAbove(() -> mainMetric(REPLICA_LAG, Map.of("event", "participant_result", "result", "success")),
                resultLagBefore + 1)).isGreaterThan(resultLagBefore + 1);
        assertThat(awaitMetricAbove(() -> mainMetric(REPLICA_LAG, Map.of("event", "room_combos", "result", "success")),
                combosLagBefore)).isGreaterThan(combosLagBefore);

        // then - 대조(I5, D-131) — 세션이 이 콤보를 센 뒤 네 kind 모두 메인의 모든 인스턴스와 같아진다
        assertThat(awaitMetricAbove(() -> sessionMetric(RECONCILE_COUNT, Map.of("kind", "combos")), combosBefore))
                .isGreaterThan(combosBefore);
        for (String kind : List.of("records", "segments", "splits", "combos")) {
            assertThat(awaitReconciled(kind)).as(() -> reconcileMismatch(kind)).isTrue();
        }
    }

    private static Map<String, Object> waitOn(RunningWebSocket socket, long room) {
        socket.send("RUNNING_WAIT", Map.of("runningRoomId", room));
        return data(socket.await("RUNNING_WAITING"));
    }

    private static void assertReady(RunningWebSocket socket, long room, LocalDateTime start) {
        Map<String, Object> ready = data(socket.await("RUNNING_READY", READY_TIMEOUT));
        assertThat(((Number) ready.get("runningRoomId")).longValue()).isEqualTo(room);
        assertThat(LocalDateTime.parse((String) ready.get("scheduledStartAt"))).isEqualTo(start);
        assertThat(((Number) ready.get("startsInMs")).longValue()).isBetween(0L, READY_OFFSET_MS);
    }

    private static void start(RunningWebSocket socket, long room) {
        socket.send("RUNNING_START", Map.of("runningRoomId", room));
        socket.await("RUNNING_STARTED");
    }

    // 시작 판정의 빈 콤보 통지를 흘려보내며 첫 배치 전까지 기다린다
    private static void drainStart(RunningWebSocket first, RunningWebSocket second) {
        first.drainFor(BEFORE_FIRST_BATCH);
        second.drainFor(Duration.ofMillis(100));
    }

    // 앞사람의 판정이 저장 · 발행된 뒤에 뒷사람이 보낸다 — 두 배치가 동시에 판정되면 그 배치에서는 붙지 않는다
    private void sendInTurn(RunningWebSocket first, RunningWebSocket second, int from) {
        sendBatch(first, from);
        first.await("RUNNING_COMBO_UPDATED", COMBO_TIMEOUT);
        sendBatch(second, from);
    }

    // from부터 POINTS_PER_BATCH개 — 북쪽으로 곧게 뛴다. 두 사람 모두 같은 길이다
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

    // 그 상대가 조건을 채운 채 실린 콤보 통지가 올 때까지 나머지는 흘려보낸다
    private static Map<String, Object> awaitComboPeer(
            RunningWebSocket socket, TestUser partner, Predicate<Map<String, Object>> condition) {
        long deadline = System.nanoTime() + COMBO_TIMEOUT.toNanos();
        while (true) {
            Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IllegalStateException("%s와의 콤보 통지를 %s 안에 받지 못했습니다"
                        .formatted(partner.userId(), COMBO_TIMEOUT));
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> peers =
                    (List<Map<String, Object>>) data(socket.await("RUNNING_COMBO_UPDATED", remaining)).get("peers");
            Optional<Map<String, Object>> peer =
                    peers.stream().filter(candidate -> partner.userId().equals(candidate.get("userId"))).findFirst();
            if (peer.isPresent() && condition.test(peer.get())) {
                return peer.get();
            }
        }
    }

    private static int count(Map<String, Object> peer) {
        return ((Number) peer.get("comboCount")).intValue();
    }

    // 구간 번호 | 횟수가 있는가 | 두 사람의 달성 위치 | 시각(초) — 두 DB의 표 모양이 같아 같은 SQL을 돌린다.
    // 시각은 초까지 본다 — 계약 시각이 초 단위라 메인 사본에는 밀리초가 없다
    private static String combosOf(long room) {
        return """
                SELECT segment_number || '|' || (combo_count >= 1) || '|' || first_route_polyline || '|'
                       || second_route_polyline || '|' || date_trunc('second', start_at) || '|'
                       || date_trunc('second', end_at)
                FROM running_combos WHERE running_room_id = %d ORDER BY segment_number
                """.formatted(room);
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

    // 기록 번호 · 거리 · 구간 수 — 메인 사본과 러닝 DB 정본에 같은 SQL을 돌린다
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

    // 러닝 DB 정본의 거리 | 시간 | 페이스 — 6-1 응답과 견준다
    private String recordNumbers(long room, TestUser user) {
        return queryRunningDb("SELECT total_distance || '|' || total_duration || '|' || avg_pace FROM running_records "
                + "WHERE running_room_id = " + room + " AND user_id = '" + user.userId() + "'").getFirst().trim();
    }

    // 러닝 DB 정본의 시작 · 끝 — 좌표 시각이 초 단위라 사본과 같다
    private List<LocalDateTime> recordPeriod(long room, TestUser user) {
        String row = queryRunningDb("SELECT to_char(start_at, " + SECONDS_FORMAT + ") || '|' || to_char(end_at, "
                + SECONDS_FORMAT + ") FROM running_records WHERE running_room_id = " + room
                + " AND user_id = '" + user.userId() + "'").getFirst().trim();
        String[] times = row.split("\\|");
        return List.of(LocalDateTime.parse(times[0]), LocalDateTime.parse(times[1]));
    }

    private String splitCount(long room, TestUser user) {
        return queryRunningDb("""
                SELECT count(split.*)
                FROM running_records record
                JOIN running_segments segment ON segment.running_record_id = record.running_record_id
                JOIN running_splits split ON split.running_segment_id = segment.running_segment_id
                WHERE record.running_room_id = %d AND record.user_id = '%s'
                """.formatted(room, user.userId())).getFirst().trim();
    }

    // 메인이 이 방의 결과 · 콤보를 받지 못하고 보관한 까닭 — 비어 있어야 한다
    private List<String> mainArchived(long room) {
        return queryMainDb("SELECT error FROM inbox_archived_events WHERE topic = 'test.running-room.result' "
                + "AND message_key = '" + room + "'");
    }

    private Map<String, Object> singleRecordOn(TestUser user, String day) {
        Response records = get("/users/me/running-records?from=" + day + "&to=" + day, user.accessToken());
        assertThat(records.status()).isEqualTo(200);
        assertThat(records.objects("runningRecords")).hasSize(1);
        return records.objects("runningRecords").getFirst();
    }

    // 사진 한 장 — 앱처럼 원본과 작은 버전(썸네일)을 함께 올린다
    private static Map<String, Object> draftRequest(long runningRecordId) {
        Map<String, Object> image = new HashMap<>();
        image.put("mimeType", "image/jpeg");
        image.put("fileSizeBytes", SMALL_IMAGE_BYTES);
        image.put("thumbnailFileSizeBytes", THUMBNAIL_BYTES);
        image.put("fileName", "run.jpg");
        Map<String, Object> request = new HashMap<>();
        request.put("runningRecordId", runningRecordId);
        request.put("activityType", "DAILY");
        request.put("memo", "같이 뛴 날");
        request.put("visibility", "PUBLIC");
        request.put("images", List.of(image));
        return request;
    }

    // 작은 버전 key — 같은 사진 폴더의 thumbnail/ 아래에 원본 파일 이름 그대로(api-spec 9-1)
    private static String thumbnailKeyOf(String imageKey) {
        int lastSlash = imageKey.lastIndexOf('/');
        return imageKey.substring(0, lastSlash + 1) + "thumbnail/" + imageKey.substring(lastSlash + 1);
    }

    private static String seconds(LocalDateTime time) {
        return time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> playersOf(Map<String, Object> split) {
        return (List<Map<String, Object>>) split.get("players");
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("대기가 중단되었습니다", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }
}
