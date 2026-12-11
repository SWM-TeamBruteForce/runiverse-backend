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
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 세션 확정 뒤 대기 입장(M3 4단계, D-119) — RUNNING_WAIT는 상태를 바꾸지 않고 연결만 방에 올린다.
// 대기 중 끊김은 퍼지지 않고, 다시 붙으면 옛 연결은 4001로 닫히며, 같은 소켓으로 RUNNING_START를 이어 간다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 확정 뒤 대기 입장 E2E 테스트")
class SessionRunningWaitE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(5);
    private static final int DISTANCE = 3000;
    // compose localstack이 만드는 사용자 자산 버킷 — .env.test의 S3_USER_ASSET_BUCKET과 같다
    private static final String USER_ASSET_BUCKET = "runiverse-e2e-user-asset";
    private static final int SUPERSEDED = 4001;
    private static final Duration PROGRESS_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(10);
    // 늦은 끊김 · 닫힘이 오지 않는지 지켜보는 시간
    private static final Duration QUIET_WINDOW = Duration.ofSeconds(3);
    // 세션이 받은 적 없는 방
    private static final long UNKNOWN_ROOM = 999_999_999L;

    @Test
    @DisplayName("[같은 인스턴스] 대기 입장은 참가자 목록을 싣고, 대기 중 끊겨도 상대는 DISCONNECTED를 받지 않으며, 시작 전 RUNNING_START는 거절돼도 연결은 남는다")
    void waitsBeforeStart() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        OffsetDateTime startAt = startsInHalfHour();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startAt);

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken())) {
            // when
            Map<String, Object> waiting = waitOn(chulsuSocket, room);

            // then - 사진은 사용자 자산 버킷의 서명 주소, 사진이 없으면 주소도 없다
            assertThat(((Number) waiting.get("runningRoomId")).longValue()).isEqualTo(room);
            assertThat(waiting.get("scheduledStartAt")).isEqualTo(startAt.toLocalDateTime()
                    .truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
            assertThat(((Number) waiting.get("targetDistanceMeters")).intValue()).isEqualTo(DISTANCE);
            assertThat(players(waiting)).extracting(player -> (String) player.get("userId"))
                    .containsExactlyInAnyOrder(chulsu.userId(), younghee.userId());
            assertThat((String) playerOf(waiting, chulsu).get("profileImageUrl"))
                    .contains(USER_ASSET_BUCKET, profileImageKeyOf(chulsu), "X-Amz-Signature=");
            assertThat(playerOf(waiting, younghee).get("profileImageUrl")).isNull();

            // when - 영희가 대기하다 끊긴다
            try (RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
                waitOn(youngheeSocket, room);
            }

            // then - 화면 상태는 RUNNING_START부터 생긴다 — 대기 중 끊김은 알릴 것이 없다
            assertNoDisconnectOf(chulsuSocket, younghee);

            // when - 시작 시각 전에 RUNNING_START를 보낸다
            chulsuSocket.send("RUNNING_START", Map.of("runningRoomId", room));

            // then - 거절돼도 대기 연결은 그대로다
            Map<String, Object> error = chulsuSocket.awaitErrorPayload();
            assertThat(error.get("code")).isEqualTo("INVALID_ROOM_STATE");
            assertThat(error.get("sourceType")).isEqualTo("RUNNING_START");
            assertStaysOpen(chulsuSocket);
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 세션이 아직 모르는 방이면 RUNNING_SESSION_UNAVAILABLE이다 — 앱이 다시 보낸다")
    void unknownRoomIsUnavailable() {
        // given
        TestUser runner = signUpAndOnboard();

        try (RunningWebSocket socket = connectSessionRunningWebSocket(runner.accessToken())) {
            // when
            socket.send("RUNNING_WAIT", Map.of("runningRoomId", UNKNOWN_ROOM));

            // then
            Map<String, Object> error = socket.awaitErrorPayload();
            assertThat(error.get("code")).isEqualTo("RUNNING_SESSION_UNAVAILABLE");
            assertThat(error.get("sourceType")).isEqualTo("RUNNING_WAIT");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 대기한 소켓으로 RUNNING_START를 이어 보내면 닫히지 않고 시작하며, 이미 시작한 방에도 대기 입장할 수 있다")
    void startsOnWaitingSocket() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            waitOn(chulsuSocket, room);
            waitOn(youngheeSocket, room);

            // when - 철수가 대기 소켓 그대로 시작한다
            chulsuSocket.send("RUNNING_START", Map.of("runningRoomId", room));

            // then - 자기가 낸 SUPERSEDE에 닫히지 않고, 대기 중인 영희도 방 알림을 받는다
            chulsuSocket.await("RUNNING_STARTED");
            awaitProgress(youngheeSocket, chulsu, "RUNNING");
            assertStaysOpen(chulsuSocket);

            // when - 방이 이미 STARTED인데 영희가 대기 입장을 다시 보내고 이어서 시작한다
            Map<String, Object> waiting = waitOn(youngheeSocket, room);
            youngheeSocket.send("RUNNING_START", Map.of("runningRoomId", room));
            youngheeSocket.await("RUNNING_STARTED");

            // then - 철수의 연결은 대기 → 시작 뒤에도 방에 남아 영희의 시작을 받는다
            assertThat(players(waiting)).hasSize(2);
            awaitProgress(chulsuSocket, younghee, "RUNNING");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 대기 중 다시 붙으면 옛 연결은 4001로 닫히고, 새 연결은 남으며 상대는 DISCONNECTED를 받지 않는다")
    void rewaitSupersedesOldSocket() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(20, 0), DISTANCE, startsInHalfHour());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket oldSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            waitOn(chulsuSocket, room);
            waitOn(oldSocket, room);

            // when
            try (RunningWebSocket newSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
                waitOn(newSocket, room);

                // then
                assertThat(oldSocket.awaitClosed(CLOSE_TIMEOUT)).isEqualTo(SUPERSEDED);
                assertNoDisconnectOf(chulsuSocket, younghee);
                assertStaysOpen(newSocket);
            }
        }
    }

    // 확정 뒤 대기 두 건 중 '다른 인스턴스로 다시 붙기'(migration M3 나가는 조건). '다른 인스턴스에서 대기 입장 → READY 한 번'은
    // SessionRunningScheduleE2eTest.CrossInstance가 본다
    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 대기 중 다른 인스턴스로 다시 붙으면 옛 연결은 4001로 닫히고, 새 연결은 남으며 상대는 DISCONNECTED를 받지 않는다")
        void rewaitOnOtherInstance() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(21, 0), DISTANCE,
                    startsInHalfHour());

            try (RunningWebSocket chulsuSocket = connectOn(sessionDirectUrl(), chulsu);
                 RunningWebSocket oldSocket = connectOn(sessionDirectUrl(), younghee)) {
                waitOn(chulsuSocket, room);
                waitOn(oldSocket, room);

                // when
                try (RunningWebSocket newSocket = connectOn(secondSessionDirectUrl(), younghee)) {
                    waitOn(newSocket, room);

                    // then
                    assertThat(oldSocket.awaitClosed(CLOSE_TIMEOUT)).isEqualTo(SUPERSEDED);
                    assertNoDisconnectOf(chulsuSocket, younghee);
                    assertStaysOpen(newSocket);
                }
            }
        }

        private RunningWebSocket connectOn(String sessionBaseUrl, TestUser user) {
            return connectSessionRunningWebSocketOn(sessionBaseUrl, user.accessToken());
        }
    }

    private static OffsetDateTime startsInHalfHour() {
        return OffsetDateTime.now(ZoneOffset.ofHours(9)).plusMinutes(30);
    }

    // RUNNING_WAITING의 data를 돌려준다
    private static Map<String, Object> waitOn(RunningWebSocket socket, long room) {
        socket.send("RUNNING_WAIT", Map.of("runningRoomId", room));
        return data(socket.await("RUNNING_WAITING"));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> players(Map<String, Object> waiting) {
        return (List<Map<String, Object>>) waiting.get("players");
    }

    private static Map<String, Object> playerOf(Map<String, Object> waiting, TestUser user) {
        return players(waiting).stream()
                .filter(player -> user.userId().equals(player.get("userId")))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("대기 목록에 참가자가 없습니다: " + user.userId()));
    }

    // 그 사람의 그 상태 통지가 올 때까지 다른 진행 통지는 흘려보낸다
    private static void awaitProgress(RunningWebSocket socket, TestUser user, String status) {
        long deadline = System.nanoTime() + PROGRESS_TIMEOUT.toNanos();
        while (true) {
            Duration remaining = Duration.ofNanos(deadline - System.nanoTime());
            if (remaining.isNegative() || remaining.isZero()) {
                throw new IllegalStateException("%s의 %s 통지를 %s 안에 받지 못했습니다"
                        .formatted(user.userId(), status, PROGRESS_TIMEOUT));
            }
            Map<String, Object> progress = data(socket.await("RUNNING_PROGRESS_UPDATED", remaining));
            if (user.userId().equals(progress.get("userId")) && status.equals(progress.get("status"))) {
                return;
            }
        }
    }

    private static void assertNoDisconnectOf(RunningWebSocket socket, TestUser user) {
        assertThat(socket.drainFor(QUIET_WINDOW))
                .filteredOn(message -> "RUNNING_PROGRESS_UPDATED".equals(message.get("event")))
                .map(message -> data(message))
                .noneMatch(progress -> user.userId().equals(progress.get("userId"))
                        && "DISCONNECTED".equals(progress.get("status")));
    }

    private static void assertStaysOpen(RunningWebSocket socket) {
        assertThat(socket.drainFor(QUIET_WINDOW))
                .noneMatch(message -> RunningWebSocket.CLOSED_EVENT.equals(message.get("event")));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }
}
