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
import java.util.Optional;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;

// 세션 러닝 콤보(M3 콤보 단계) — 두 사람이 좌표를 보내며 30m 안에서 함께 움직이면 콤보가 붙고,
// 함께 움직인 10초마다 횟수가 오른다. 일시정지한 사람과의 콤보는 상대의 다음 판정에서 끊긴다.
// 판정은 서버 시계로 하므로 횟수를 보려면 실제로 기다린다. 방이 FINISHED로 닫히면 콤보를 러닝 DB에 옮기고
// 방 콤보 이벤트(14-4)로 메인에 보낸다(M3 끝내기 6-5). 보낸 뒤 대조 수(D-131)가 두 앱에서 같은지도 본다.
// 판정은 배치가 올 때만 하고 방 상태를 읽은 뒤 쓴다 — 두 사람의 배치가 동시에 판정되면 서로 상대의 옛 값을 봐
// 그 배치에서는 붙지 않는다(다음 배치가 붙인다, 메인과 같다). 그래서 한쪽 판정 결과를 받은 뒤에 다른 쪽이 보낸다.
// 두 사람 방은 메인 매칭으로 만들고 확정만 Kafka에 직접 넣는다(E2eTestSupport.openPairRoomOnSession)
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 러닝 콤보 E2E 테스트")
class SessionRunningComboE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(8);
    // 보관 테스트 — 시작 시각은 18 ~ 22시만 열려 있어 날짜를 하나 더 쓴다
    private static final LocalDate ARCHIVE_SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(11);
    private static final int DISTANCE = 3000;
    private static final Duration FINISH_TIMEOUT = Duration.ofSeconds(20);
    private static final Duration COMBO_TIMEOUT = Duration.ofSeconds(10);
    // 콤보 한 번 = running-combo.tick(10초). 함께 움직였다고 확인된 시각이 그만큼 벌어져야 1이 된다
    private static final Duration ONE_TICK = Duration.ofSeconds(11);
    // 시작 기준선과 첫 배치 사이 — 너무 붙으면 첫 속도가 튀어 상대 거리 보정이 판정 창을 넘는다.
    // 이 동안 시작 판정의 콤보 통지(빈 목록)를 흘려보낸다
    private static final Duration BEFORE_FIRST_BATCH = Duration.ofSeconds(2);
    // 5m × 10구간 — 두 사람이 같은 길을 같은 간격으로 뛴다
    private static final int POINTS_PER_BATCH = 11;
    private static final int SECONDS_PER_STEP = 2;
    private static final double METERS_PER_STEP = 5.0;
    private static final double METERS_PER_LATITUDE_DEGREE = 111_320.0;
    private static final double START_LATITUDE = 37.5665;
    private static final double START_LONGITUDE = 126.9780;

    // 한 테스트 안의 모든 좌표가 같은 기준시각을 써야 간격이 어긋나지 않는다 — JUnit은 테스트마다 인스턴스를 새로 만든다
    private final LocalDateTime trackStartAt = LocalDateTime.now(APP_ZONE).minusMinutes(2);

    @Test
    @DisplayName("[같은 인스턴스] 둘이 함께 움직이면 서로를 콤보 상대로 받고, 함께 10초를 넘기면 횟수가 오른다")
    void comboFormsAndCounts() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            // 시작만으로는 붙지 않는다 — 좌표가 없어 함께 움직였는지 모른다
            assertThat(start(chulsuSocket, room).get("comboPeers")).isEqualTo(List.of());
            assertThat(start(youngheeSocket, room).get("comboPeers")).isEqualTo(List.of());
            drainStart(chulsuSocket, youngheeSocket);

            // when
            sendInTurn(chulsuSocket, youngheeSocket, 0);

            // then - 보낸 사람도 받는다. 본인 콤보는 서버 시각으로 계산해 앱이 스스로 못 만든다
            Map<String, Object> chulsuPeer = awaitComboPeer(chulsuSocket, younghee, peer -> true);
            Map<String, Object> youngheePeer = awaitComboPeer(youngheeSocket, chulsu, peer -> true);
            assertThat(count(chulsuPeer)).isZero();
            assertThat(count(youngheePeer)).isZero();
            assertThat(Math.abs(((Number) chulsuPeer.get("gapMeters")).intValue())).isLessThanOrEqualTo(30);

            // when - 10초 넘게 함께 달린다
            sleep(ONE_TICK);
            sendInTurn(chulsuSocket, youngheeSocket, POINTS_PER_BATCH);

            // then
            Map<String, Object> counted = awaitComboPeer(chulsuSocket, younghee, peer -> count(peer) >= 1);
            assertThat(((Number) counted.get("maxComboCount")).intValue()).isGreaterThanOrEqualTo(1);
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 다시 붙으면 RUNNING_STARTED의 comboPeers에 살아 있는 콤보가 실린다")
    void reconnectSnapshotCarriesCombo() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken())) {
            start(chulsuSocket, room);
            try (RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
                start(youngheeSocket, room);
                drainStart(chulsuSocket, youngheeSocket);
                sendInTurn(chulsuSocket, youngheeSocket, 0);
                awaitComboPeer(chulsuSocket, younghee, peer -> true);
            }

            // when - 영희가 다시 붙는다. 이미 판정에 들어온 참가자라 기준선을 다시 세우지 않는다
            try (RunningWebSocket youngheeAgain = connectSessionRunningWebSocket(younghee.accessToken())) {
                Map<String, Object> resumed = start(youngheeAgain, room);

                // then
                assertThat((List<?>) resumed.get("comboPeers"))
                        .singleElement()
                        .satisfies(peer -> assertThat(((Map<?, ?>) peer).get("userId")).isEqualTo(chulsu.userId()));
            }
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 한쪽이 멈추면 상대의 다음 판정에서 콤보가 끊겨 둘 다 빈 목록을 받는다")
    void pauseBreaksCombo() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(20, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(youngheeSocket, room);
            drainStart(chulsuSocket, youngheeSocket);
            sendInTurn(chulsuSocket, youngheeSocket, 0);
            awaitComboPeer(chulsuSocket, younghee, peer -> true);
            awaitComboPeer(youngheeSocket, chulsu, peer -> true);

            // when - 영희가 멈춘 뒤 철수가 계속 달린다
            youngheeSocket.send("RUNNING_PAUSE", Map.of());
            awaitProgressStatus(chulsuSocket, younghee, "PAUSED");
            sendBatch(chulsuSocket, POINTS_PER_BATCH);

            // then - 일시정지는 봐주지 않고 바로 끊는다. 끊긴 쪽에게도 알린다
            awaitComboWithout(chulsuSocket, younghee);
            awaitComboWithout(youngheeSocket, chulsu);
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 콤보가 쌓인 방이 FINISHED로 닫히면 콤보를 러닝 DB에 옮기고 같은 값이 메인에도 남아 대조 수가 같다")
    void finishedRoomArchivesCombos() {
        // given - 함께 10초를 넘겨 콤보 1을 쌓는다. 대조 게이지는 6시간 창 전체라 앞선 테스트 몫이 있어 기준값을 잡는다
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, ARCHIVE_SLOT_DATE.atTime(18, 0), DISTANCE, startedMinuteAgo());
        double combosBefore = sessionMetric(RECONCILE_COUNT, Map.of("kind", "combos"));

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(youngheeSocket, room);
            drainStart(chulsuSocket, youngheeSocket);
            sendInTurn(chulsuSocket, youngheeSocket, 0);
            awaitComboPeer(chulsuSocket, younghee, peer -> true);
            sleep(ONE_TICK);
            sendInTurn(chulsuSocket, youngheeSocket, POINTS_PER_BATCH);
            awaitComboPeer(chulsuSocket, younghee, peer -> count(peer) >= 1);
            // 기록 최소 기준(100m · 60초, running-finish.*)을 넘기도록 한 배치 더 — 5m × 32구간 = 160m · 64초
            sendInTurn(chulsuSocket, youngheeSocket, POINTS_PER_BATCH * 2);

            // when - 둘 다 끝낸다. 마지막 러너가 끝내 방이 닫힌다
            chulsuSocket.send("RUNNING_FINISH", Map.of("forced", true));
            chulsuSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);
            youngheeSocket.send("RUNNING_FINISH", Map.of("forced", true));
            youngheeSocket.await("RUNNING_FINISHED", FINISH_TIMEOUT);

            // then - 이어지던 관계는 닫힐 때 구간이 된다. 두 사람 모두 기록이 있어 달성 위치가 실린다.
            // 시각은 초까지 본다 — 계약 시각(OutboxEventWriter.offsetTime)이 초 단위라 메인 사본에는 밀리초가 없다
            String combos = """
                    SELECT segment_number || '|' || (combo_count >= 1) || '|' || first_route_polyline || '|'
                           || second_route_polyline || '|' || date_trunc('second', start_at) || '|'
                           || date_trunc('second', end_at)
                    FROM running_combos WHERE running_room_id = %d ORDER BY segment_number
                    """.formatted(room);
            List<String> archived = awaitRunningDb(combos, rows -> !rows.isEmpty());
            assertThat(archived).singleElement().satisfies(row -> assertThat(row).startsWith("1|true|"));
            // 같은 토픽 · 같은 방 key의 마지막 이벤트로 메인에 간다
            assertThat(awaitMainDb(combos, rows -> !rows.isEmpty()))
                    .as("콤보가 메인에 반영되지 않았다 — 보관 표(inbox_archived_events)를 본다")
                    .isEqualTo(archived);
        }
        // 대조(I5, D-131) — 세션이 이 콤보를 센 뒤 메인의 모든 인스턴스가 같은 수가 된다. 두 사람 기록도 함께 견준다
        assertThat(awaitMetricAbove(() -> sessionMetric(RECONCILE_COUNT, Map.of("kind", "combos")), combosBefore))
                .isGreaterThan(combosBefore);
        for (String kind : List.of("records", "segments", "splits", "combos")) {
            assertThat(awaitReconciled(kind)).as(() -> reconcileMismatch(kind)).isTrue();
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 세션 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션에 붙은 두 사람도 서로를 콤보 상대로 받는다")
        void comboCrossesInstances() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(21, 0), DISTANCE, startedMinuteAgo());

            try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocketOn(sessionDirectUrl(), chulsu.accessToken());
                 RunningWebSocket youngheeSocket =
                         connectSessionRunningWebSocketOn(secondSessionDirectUrl(), younghee.accessToken())) {
                start(chulsuSocket, room);
                start(youngheeSocket, room);
                drainStart(chulsuSocket, youngheeSocket);

                // when
                sendInTurn(chulsuSocket, youngheeSocket, 0);

                // then - 판정은 영희 쪽 인스턴스에서 나고 방 채널을 건너 철수에게 온다
                awaitComboPeer(chulsuSocket, younghee, peer -> true);
                awaitComboPeer(youngheeSocket, chulsu, peer -> true);
            }
        }
    }

    // RUNNING_STARTED의 data를 돌려준다
    private static Map<String, Object> start(RunningWebSocket socket, long room) {
        socket.send("RUNNING_START", Map.of("runningRoomId", room));
        return data(socket.await("RUNNING_STARTED"));
    }

    // 시작 판정의 빈 콤보 통지를 흘려보내며 첫 배치 전까지 기다린다
    private static void drainStart(RunningWebSocket first, RunningWebSocket second) {
        first.drainFor(BEFORE_FIRST_BATCH);
        second.drainFor(Duration.ofMillis(100));
    }

    // 앞사람의 판정이 저장 · 발행된 뒤에 뒷사람이 보낸다 — 보낸 사람은 자기 판정의 통지를 항상 받는다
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
            Optional<Map<String, Object>> peer = peerOf(nextCombo(socket, deadline, partner), partner);
            if (peer.isPresent() && condition.test(peer.get())) {
                return peer.get();
            }
        }
    }

    private static void awaitComboWithout(RunningWebSocket socket, TestUser partner) {
        long deadline = System.nanoTime() + COMBO_TIMEOUT.toNanos();
        while (peerOf(nextCombo(socket, deadline, partner), partner).isPresent()) {
            // 끊기기 전 통지는 흘려보낸다
        }
    }

    private static List<Map<String, Object>> nextCombo(RunningWebSocket socket, long deadline, TestUser partner) {
        Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
        if (remaining.isNegative() || remaining.isZero()) {
            throw new IllegalStateException("%s와의 콤보 통지를 %s 안에 받지 못했습니다"
                    .formatted(partner.userId(), COMBO_TIMEOUT));
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> peers =
                (List<Map<String, Object>>) data(socket.await("RUNNING_COMBO_UPDATED", remaining)).get("peers");
        return peers;
    }

    private static Optional<Map<String, Object>> peerOf(List<Map<String, Object>> peers, TestUser partner) {
        return peers.stream().filter(peer -> partner.userId().equals(peer.get("userId"))).findFirst();
    }

    private static void awaitProgressStatus(RunningWebSocket socket, TestUser user, String status) {
        long deadline = System.nanoTime() + COMBO_TIMEOUT.toNanos();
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

    private static int count(Map<String, Object> peer) {
        return ((Number) peer.get("comboCount")).intValue();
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
