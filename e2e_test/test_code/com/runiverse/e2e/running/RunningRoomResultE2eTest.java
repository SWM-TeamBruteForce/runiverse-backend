package com.runiverse.e2e.running;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

// 세션이 보낸 러닝 결과(14-3 · 14-4)를 메인이 받아 사본에 적는다 — 정해진 값과 실패 경우를 보려고 계약 픽스처를 브로커에 직접 넣는다
// (세션 끝내기에서 오는 진짜 흐름은 SessionRunningFinishE2eTest · SessionRunningFullFlowE2eTest가 본다).
// 단위 테스트가 못 보는 것을 배포 이미지로 본다(D-112 13): 손으로 쓴 SQL(없을 때만 넣기 · 일괄 UPDATE) · Redis 쿨다운 스크립트 ·
// 오류 처리기의 보관 · 반영 뒤 6-1 · 6-2 · 7-1 읽기. 방과 참가 행은 혼자 달리기 API로 메인에 만든다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 러닝 결과 반영 E2E 테스트")
class RunningRoomResultE2eTest extends E2eTestSupport {

    private static final String RESULT_FIXTURE = "running-room.result/participant-result";
    private static final String NO_RECORD_FIXTURE = "running-room.result/participant-result-no-record";
    private static final String COMBOS_FIXTURE = "running-room.result/room-combos";
    private static final String RESULT_TOPIC = contractTopic(RESULT_FIXTURE);
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    // 픽스처 기록의 날짜 · 확정 시각 — 7-1은 이 하루로 부른다
    private static final String RECORD_DAY = "2026-12-01";
    private static final String FINALIZED_AT = "2026-12-01 21:42:10";
    // 픽스처의 조각 번호 — 실행마다 새 번호로 바꾼다
    private static final long FIXTURE_SEGMENT_1 = 1_000_003L;
    private static final long FIXTURE_SEGMENT_2 = 1_000_004L;
    private static final long MINUTE_MS = 60_000L;
    private static final String MESSAGES = "runiverse_kafka_messages_total";
    private static final String LAG_COUNT = "runiverse_running_replica_lag_seconds_count";
    private static final Map<String, String> RESULT_SUCCESS = Map.of("domain", "running",
            "event", "running-room.result", "result", "success", "reason", "none");
    private static final Map<String, String> RESULT_ARCHIVED = Map.of("domain", "running",
            "event", "running-room.result", "result", "failure", "reason", "ARCHIVED");
    private static final Map<String, String> LAG_SUCCESS = Map.of("event", "participant_result", "result", "success");

    private record Seat(TestUser user, long runningRoomId, long runningPlayerId) {

        String key() {
            return Long.toString(runningRoomId);
        }
    }

    @Test
    @DisplayName("기록 있는 결과를 받으면 사본 · 끝 상태 · 방 닫힘이 남고 6-1 · 6-2 · 7-1에 보인다 — 다시 받아도 한 벌이다")
    void recordResultIsAppliedOnceAndReadable() {
        // given
        Seat seat = openSolo();
        long recordId = runningDbId();
        ObjectNode body = resultBody(seat, recordId);
        String eventId = uuidV7().toString();

        // when
        produceToKafka(RESULT_TOPIC, seat.key(), eventId, body);

        // then - 참가는 끝 상태로, 자리는 풀린다
        assertThat(awaitMainDb(playerState(seat), rows -> rows.equals(List.of("COMPLETED|t|f"))))
                .as("결과가 반영되지 않았다 — 보관 표(inbox_archived_events)에 거절 까닭이 있는지 본다")
                .containsExactly("COMPLETED|t|f");
        // 기록 · 조각은 받은 번호 그대로, 사본 created_at은 확정 시각이다
        assertThat(queryMainDb("""
                SELECT running_record_id, total_distance, avg_cadence, created_at
                FROM running_records WHERE running_room_id = %d
                """.formatted(seat.runningRoomId())))
                .containsExactly(recordId + "|5000|168|" + FINALIZED_AT);
        assertThat(queryMainDb("""
                SELECT running_segment_id, segment_number FROM running_segments
                WHERE running_record_id = %d ORDER BY segment_number
                """.formatted(recordId)))
                .containsExactly((recordId + 1) + "|1", (recordId + 2) + "|2");
        assertThat(queryMainDb(splitCount(recordId))).containsExactly("3");
        assertThat(queryMainDb("SELECT status, close_at FROM running_rooms WHERE running_room_id = "
                + seat.runningRoomId())).containsExactly("FINISHED|" + FINALIZED_AT);
        // inbox에는 본문 대신 요약이 남는다
        assertThat(queryMainDb("""
                SELECT payload->>'running_record_id', payload->>'split_count', payload ? 'record'
                FROM inbox_events WHERE topic = '%s' AND event_id = '%s'
                """.formatted(RESULT_TOPIC, eventId)))
                .containsExactly(recordId + "|3|f");
        assertThat(get("/users/me/status", seat.user().accessToken()).text("status")).isEqualTo("IDLE");

        // 6-1 — 사본으로 결과 요약을 낸다
        Response results = get("/running-rooms/" + seat.runningRoomId() + "/results", seat.user().accessToken());
        assertThat(results.status()).isEqualTo(200);
        assertThat(results.text("startedAt")).isEqualTo("2026-12-01T21:00:03");
        assertThat(results.text("finishedAt")).isEqualTo("2026-12-01T21:41:55");
        assertThat(results.list("routes")).hasSize(2);
        List<Map<String, Object>> players = results.objects("players");
        assertThat(players).hasSize(1);
        assertThat(players.get(0))
                .containsEntry("userId", seat.user().userId())
                .containsEntry("status", "COMPLETED")
                .containsEntry("totalDistanceMeters", 5000)
                .containsEntry("totalDurationSeconds", 2512)
                .containsEntry("averagePaceSecondsPerKm", 502)
                .containsEntry("averageCadenceSpm", 168)
                .containsEntry("totalElevationGainMeters", 22);

        // 6-2 — 메인이 새로 매긴 구간 번호로도 같은 구간 셋이 나온다
        Response splits = get("/running-rooms/" + seat.runningRoomId() + "/split-results",
                seat.user().accessToken());
        assertThat(splits.status()).isEqualTo(200);
        assertThat(splits.number("totalDistanceMeters")).isEqualTo(5000);
        assertThat(splits.objects("splits")).extracting(split -> split.get("splitNumber"))
                .containsExactly(1, 2, 3);

        // 7-1 — 기록 목록에 한 건
        Response records = get("/users/me/running-records?from=" + RECORD_DAY + "&to=" + RECORD_DAY,
                seat.user().accessToken());
        assertThat(records.status()).isEqualTo(200);
        assertThat(records.objects("runningRecords")).singleElement().satisfies(record -> {
            assertThat(((Number) record.get("runningRoomId")).longValue()).isEqualTo(seat.runningRoomId());
            assertThat(record.get("totalDistanceMeters")).isEqualTo(5000);
        });

        // when - 같은 id로 다시, 이어서 같은 결과를 새 id로 보낸다(세션의 다시 보내기 · 대조는 새 id를 붙인다)
        produceToKafka(RESULT_TOPIC, seat.key(), eventId, body);
        String laterEventId = uuidV7().toString();
        produceToKafka(RESULT_TOPIC, seat.key(), laterEventId, body);

        // then - 같은 방은 한 파티션이라 나중 것이 inbox에 있으면 앞의 중복도 처리가 끝났다
        assertThat(awaitMainDb(inboxCount(laterEventId), rows -> rows.equals(List.of("1"))))
                .containsExactly("1");
        assertThat(queryMainDb(inboxCount(eventId))).containsExactly("1");
        // 보관으로 넘어간 것이 아니라 걸러졌다 — 행 수만으로는 둘을 못 가른다
        assertThat(queryMainDb(archivedErrors(seat))).isEmpty();
        assertThat(queryMainDb("SELECT count(*) FROM running_records WHERE running_room_id = "
                + seat.runningRoomId())).containsExactly("1");
        assertThat(queryMainDb(splitCount(recordId))).containsExactly("3");
    }

    @Test
    @DisplayName("쿨다운은 그 절대 시각으로 건다 — 더 긴 쿨다운은 두고, 짧은 것은 늘리고, 지난 시각이면 걸지 않는다")
    void cooldownExtendsOnlyWhenLater() {
        // given - 넷 모두 노쇼 페널티로 끝나 20분 뒤까지 쿨다운이다(마지막만 이미 지난 시각)
        Seat noKey = openSolo();
        Seat longer = openSolo();
        Seat shorter = openSolo();
        Seat past = openSolo();
        OffsetDateTime until = OffsetDateTime.now(KST).plusMinutes(20).truncatedTo(ChronoUnit.SECONDS);
        mainRedisCommand("SET", cooldownKey(longer), "1", "PX", Long.toString(60 * MINUTE_MS));
        mainRedisCommand("SET", cooldownKey(shorter), "1", "PX", Long.toString(MINUTE_MS));

        // when
        produceToKafka(RESULT_TOPIC, noKey.key(), uuidV7().toString(), noShowBody(noKey, until));
        produceToKafka(RESULT_TOPIC, longer.key(), uuidV7().toString(), noShowBody(longer, until));
        produceToKafka(RESULT_TOPIC, shorter.key(), uuidV7().toString(), noShowBody(shorter, until));
        produceToKafka(RESULT_TOPIC, past.key(), uuidV7().toString(), noShowBody(past, until.minusMinutes(21)));

        // then
        for (Seat seat : List.of(noKey, longer, shorter, past)) {
            assertThat(awaitMainDb(playerState(seat), rows -> rows.equals(List.of("MATCHED_LEFT_PENALTY|t|f"))))
                    .as("결과가 반영되지 않았다 — 보관 표(inbox_archived_events)를 본다")
                    .containsExactly("MATCHED_LEFT_PENALTY|t|f");
        }
        // 반영까지 걸린 시간만큼 줄어 있다 — 넉넉히 2분을 둔다
        assertThat(pttl(noKey)).isBetween(18 * MINUTE_MS, 20 * MINUTE_MS);
        assertThat(pttl(longer)).isGreaterThan(55 * MINUTE_MS);
        assertThat(pttl(shorter)).isBetween(18 * MINUTE_MS, 20 * MINUTE_MS);
        assertThat(pttl(past)).as("키가 없다").isEqualTo(-2L);
        // 쿨다운이 걸린 채 자리가 풀렸다 — 상태 API가 쿨다운 끝 시각을 보인다
        Response status = get("/users/me/status", noKey.user().accessToken());
        assertThat(status.text("status")).isEqualTo("IDLE");
        assertThat(status.text("cooldownUntil")).isNotNull();
    }

    @Test
    @DisplayName("방 콤보는 자연키로 한 번만 넣고, 경로 점 수가 어긋난 메시지는 통째로 보관한 뒤 다음 메시지를 받는다")
    void roomCombosAreAppliedOnceAndBrokenOnesArchived() {
        // given - 쌍은 정렬해 보낸다(DB CHECK first < second). 콤보의 사용자는 논리 참조라 가입시키지 않는다
        Seat seat = openSolo();
        List<String> pair = Stream.of(uuidV7(), uuidV7()).map(UUID::toString).sorted().toList();
        ObjectNode body = combosBody(seat, pair);
        String eventId = uuidV7().toString();

        // when
        produceToKafka(RESULT_TOPIC, seat.key(), eventId, body);

        // then
        String combos = """
                SELECT segment_number, combo_count, first_route_polyline IS NULL
                FROM running_combos WHERE running_room_id = %d ORDER BY segment_number
                """.formatted(seat.runningRoomId());
        assertThat(awaitMainDb(combos, rows -> rows.size() == 2))
                .as("콤보가 반영되지 않았다 — 보관 표(inbox_archived_events)를 본다")
                .containsExactly("1|3|f", "2|2|t");

        // when - 같은 콤보를 새 id로, 이어서 점 수가 어긋난 콤보를 섞은 메시지, 마지막으로 정상 메시지를 보낸다
        produceToKafka(RESULT_TOPIC, seat.key(), uuidV7().toString(), body);
        ObjectNode broken = combosBody(seat, pair);
        ((ObjectNode) broken.get("combos").get(0)).put("segment_number", 3).put("combo_count", 4);
        String brokenEventId = uuidV7().toString();
        produceToKafka(RESULT_TOPIC, seat.key(), brokenEventId, broken);
        String lastEventId = uuidV7().toString();
        produceToKafka(RESULT_TOPIC, seat.key(), lastEventId, body);

        // then - 막히지 않고 마지막 메시지까지 받았다
        assertThat(awaitMainDb(inboxCount(lastEventId), rows -> rows.equals(List.of("1"))))
                .containsExactly("1");
        assertThat(queryMainDb(combos)).containsExactly("1|3|f", "2|2|t");
        assertThat(queryMainDb(inboxCount(brokenEventId))).containsExactly("0");
        assertThat(queryMainDb(archivedErrors(seat))).singleElement().asString()
                .contains("RunningResultNotApplicableException", "콤보 경로 점 수");
    }

    @Test
    @DisplayName("쓸 수 없는 참가자 결과는 보관하고 넘어간다 — 같은 방의 다음 결과는 그대로 반영된다")
    void unusableResultsAreArchivedWithoutBlocking() {
        // given
        Seat seat = openSolo();
        long recordId = runningDbId();
        // 반영 서비스가 거르는 결과 — 메인의 (방, 사용자) 참가 번호와 다르다
        ObjectNode wrongPlayer = resultBody(seat, recordId);
        wrongPlayer.put("running_player_id", seat.runningPlayerId() + 1_000_000L);
        // 매퍼가 거르는 결과 — 탈퇴 정산은 정리 완료(14-6)로만 온다
        ObjectNode deletion = resultBody(seat, recordId);
        deletion.put("end_reason", "ACCOUNT_DELETION");
        String wrongPlayerEventId = uuidV7().toString();

        // when
        produceToKafka(RESULT_TOPIC, seat.key(), wrongPlayerEventId, wrongPlayer);
        produceToKafka(RESULT_TOPIC, seat.key(), uuidV7().toString(), deletion);
        produceToKafka(RESULT_TOPIC, seat.key(), uuidV7().toString(),
                noShowBody(seat, OffsetDateTime.now(KST).plusMinutes(20).truncatedTo(ChronoUnit.SECONDS)));

        // then - 뒤의 정상 결과가 반영됐다
        assertThat(awaitMainDb(playerState(seat), rows -> rows.equals(List.of("MATCHED_LEFT_PENALTY|t|f"))))
                .containsExactly("MATCHED_LEFT_PENALTY|t|f");
        // 거른 둘은 까닭과 함께 보관됐고, 아무것도 남기지 않았다(inbox · 기록 사본 모두 롤백)
        List<String> errors = queryMainDb(archivedErrors(seat));
        assertThat(errors).hasSize(2);
        assertThat(errors.get(0)).contains("RunningResultNotApplicableException", "참가 번호가 다르다");
        assertThat(errors.get(1)).contains("InvalidRunningRoomResultMessageException", "ACCOUNT_DELETION");
        assertThat(queryMainDb(inboxCount(wrongPlayerEventId))).containsExactly("0");
        assertThat(queryMainDb("SELECT count(*) FROM running_records WHERE running_record_id = " + recordId))
                .containsExactly("0");
    }

    @Test
    @DisplayName("받은 결과는 지표로 센다 — 반영하면 성공과 반영 지연, 보관하면 ARCHIVED 실패")
    void resultsAreCountedInMetrics() {
        // given
        Seat seat = openSolo();
        ObjectNode deletion = resultBody(seat, runningDbId());
        deletion.put("end_reason", "ACCOUNT_DELETION");
        double applied = mainMetric(MESSAGES, RESULT_SUCCESS);
        double archived = mainMetric(MESSAGES, RESULT_ARCHIVED);
        double lagCount = mainMetric(LAG_COUNT, LAG_SUCCESS);

        // when - 매퍼가 거르는 결과 하나, 반영되는 결과 하나
        produceToKafka(RESULT_TOPIC, seat.key(), uuidV7().toString(), deletion);
        produceToKafka(RESULT_TOPIC, seat.key(), uuidV7().toString(),
                noShowBody(seat, OffsetDateTime.now(KST).plusMinutes(20).truncatedTo(ChronoUnit.SECONDS)));

        // then
        assertThat(awaitMetricAbove(() -> mainMetric(MESSAGES, RESULT_SUCCESS), applied)).isGreaterThan(applied);
        assertThat(awaitMetricAbove(() -> mainMetric(MESSAGES, RESULT_ARCHIVED), archived)).isGreaterThan(archived);
        assertThat(awaitMetricAbove(() -> mainMetric(LAG_COUNT, LAG_SUCCESS), lagCount)).isGreaterThan(lagCount);
    }

    // 혼자 달리기 방 — 만드는 순간 메인에 방 · 참가 행이 생기고, 예약 작업이 없어 다른 테스트에 닿지 않는다
    private Seat openSolo() {
        TestUser user = signUpAndOnboard();
        Response opened = post("/running-rooms/solo", Map.of(), user.accessToken());
        assertThat(opened.status()).isEqualTo(201);
        long runningRoomId = opened.number("runningRoomId");
        List<String> player = queryMainDb("""
                SELECT running_player_id FROM running_room_sessions
                WHERE running_room_id = %d AND user_id = '%s'
                """.formatted(runningRoomId, user.userId()));
        assertThat(player).hasSize(1);
        return new Seat(user, runningRoomId, Long.parseLong(player.get(0)));
    }

    // 픽스처의 기록 있는 결과를 이 자리의 방 · 사용자 · 참가 번호와 새 기록 · 조각 번호로 바꾼다
    private static ObjectNode resultBody(Seat seat, long recordId) {
        ObjectNode body = contractValue(RESULT_FIXTURE);
        body.put("running_room_id", seat.runningRoomId());
        body.put("user_id", seat.user().userId());
        body.put("running_player_id", seat.runningPlayerId());
        ObjectNode record = (ObjectNode) body.get("record");
        record.put("running_record_id", recordId);
        ArrayNode segments = (ArrayNode) record.get("segments");
        ((ObjectNode) segments.get(0)).put("running_segment_id", recordId + 1);
        ((ObjectNode) segments.get(1)).put("running_segment_id", recordId + 2);
        ArrayNode splitSegments = (ArrayNode) record.get("splits").get("running_segment_id");
        for (int i = 0; i < splitSegments.size(); i++) {
            long fixtureSegment = splitSegments.get(i).asLong();
            assertThat(fixtureSegment).isIn(FIXTURE_SEGMENT_1, FIXTURE_SEGMENT_2);
            splitSegments.set(i, splitSegments.numberNode(
                    fixtureSegment == FIXTURE_SEGMENT_1 ? recordId + 1 : recordId + 2));
        }
        return body;
    }

    private static ObjectNode noShowBody(Seat seat, OffsetDateTime cooldownUntil) {
        ObjectNode body = contractValue(NO_RECORD_FIXTURE);
        body.put("running_room_id", seat.runningRoomId());
        body.put("user_id", seat.user().userId());
        body.put("running_player_id", seat.runningPlayerId());
        body.put("cooldown_until", cooldownUntil.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        return body;
    }

    private static ObjectNode combosBody(Seat seat, List<String> pair) {
        ObjectNode body = contractValue(COMBOS_FIXTURE);
        body.put("running_room_id", seat.runningRoomId());
        for (var combo : body.get("combos")) {
            ((ObjectNode) combo).put("first_user_id", pair.get(0)).put("second_user_id", pair.get(1));
        }
        return body;
    }

    private static String playerState(Seat seat) {
        return """
                SELECT player.status, player.deleted_at IS NOT NULL, session.is_connected
                FROM running_players player
                JOIN running_room_sessions session ON session.running_player_id = player.running_player_id
                WHERE player.running_player_id = %d
                """.formatted(seat.runningPlayerId());
    }

    private static String splitCount(long recordId) {
        return """
                SELECT count(*) FROM running_splits split
                JOIN running_segments segment ON segment.running_segment_id = split.running_segment_id
                WHERE segment.running_record_id = %d
                """.formatted(recordId);
    }

    private static String inboxCount(String eventId) {
        return "SELECT count(*) FROM inbox_events WHERE topic = '%s' AND event_id = '%s'"
                .formatted(RESULT_TOPIC, eventId);
    }

    private static String archivedErrors(Seat seat) {
        return """
                SELECT error FROM inbox_archived_events WHERE topic = '%s' AND message_key = '%s'
                ORDER BY kafka_offset
                """.formatted(RESULT_TOPIC, seat.key());
    }

    private static String cooldownKey(Seat seat) {
        return "match:cooldown:" + seat.user().userId();
    }

    private long pttl(Seat seat) {
        return Long.parseLong(mainRedisCommand("PTTL", cooldownKey(seat)).trim());
    }

    // 러닝 DB 번호 구간(1,000,000 이상, D-90)에서 실행마다 새 번호 — 조각은 그 뒤 두 번호를 쓴다
    private static long runningDbId() {
        return ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L);
    }

    // 사용자 · 이벤트 id는 보내는 쪽처럼 UUIDv7로 만든다 — 콤보 쌍의 정렬이 Postgres 순서와 같으려면 v7이어야 한다
    private static UUID uuidV7() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        long msb = (System.currentTimeMillis() << 16) | 0x7000L | (random.nextLong() & 0x0FFFL);
        long lsb = (random.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
    }
}
