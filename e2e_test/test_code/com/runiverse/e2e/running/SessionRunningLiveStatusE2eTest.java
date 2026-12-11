package com.runiverse.e2e.running;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;

// 세션 러닝 화면 상태(M3 3-3) — 시작은 RUNNING, 연결이 끊기면 상대에게 DISCONNECTED, 다시 붙으면 RUNNING.
// 갈아타기로 닫힌 연결은 끊김을 퍼뜨리지 않는다(D-118 2).
// 두 사람 방은 메인 매칭으로 만들고 확정만 Kafka에 직접 넣는다(E2eTestSupport.openPairRoomOnSession).
// 시작 시각은 이미 지난 것으로 실어 바로 RUNNING_START가 통과하게 한다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 러닝 화면 상태 E2E 테스트")
class SessionRunningLiveStatusE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(4);
    private static final int DISTANCE = 3000;
    private static final Duration PROGRESS_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(10);
    // 늦은 끊김이 오지 않는지 지켜보는 시간
    private static final Duration QUIET_WINDOW = Duration.ofSeconds(3);
    // compose localstack이 만드는 사용자 자산 버킷 — .env.test의 S3_USER_ASSET_BUCKET과 같다
    private static final String USER_ASSET_BUCKET = "runiverse-e2e-user-asset";

    @Test
    @DisplayName("[같은 인스턴스] 상대가 시작하면 RUNNING, 끊기면 DISCONNECTED, 다시 붙으면 RUNNING을 받는다 — 스냅샷은 상대 상태 · 사진 서명 주소를 싣는다")
    void statusFollowsConnection() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken())) {
            // 영희는 아직 한 번도 붙지 않았다 — 상태가 없으면 DISCONNECTED다
            Map<String, Object> chulsuStarted = start(chulsuSocket, room);
            assertThat(statusOf(chulsuStarted, younghee)).isEqualTo("DISCONNECTED");
            // 사진은 사용자 자산 버킷의 서명 주소, 사진이 없으면 주소도 없다
            assertThat((String) playerOf(chulsuStarted, chulsu).get("profileImageUrl"))
                    .contains(USER_ASSET_BUCKET, profileImageKeyOf(chulsu), "X-Amz-Signature=");
            assertThat(playerOf(chulsuStarted, younghee).get("profileImageUrl")).isNull();

            // when - 영희가 붙어 시작한다
            try (RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
                Map<String, Object> youngheeStarted = start(youngheeSocket, room);

                // then
                awaitProgress(chulsuSocket, younghee, "RUNNING");
                assertThat(statusOf(youngheeStarted, chulsu)).isEqualTo("RUNNING");
            }

            // when - 영희의 소켓이 닫혔다
            // then
            awaitProgress(chulsuSocket, younghee, "DISCONNECTED");

            // when - 영희가 다시 붙는다
            try (RunningWebSocket youngheeAgain = connectSessionRunningWebSocket(younghee.accessToken())) {
                start(youngheeAgain, room);

                // then
                awaitProgress(chulsuSocket, younghee, "RUNNING");
            }
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 다시 붙어 옛 연결이 4001로 닫혀도 상대는 DISCONNECTED를 받지 않는다")
    void supersededCloseDoesNotSpreadDisconnect() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket oldSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            start(chulsuSocket, room);
            start(oldSocket, room);
            awaitProgress(chulsuSocket, younghee, "RUNNING");

            // when
            try (RunningWebSocket newSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
                start(newSocket, room);
                assertThat(oldSocket.awaitClosed(CLOSE_TIMEOUT)).isEqualTo(4001);

                // then - 갈아타기가 먼저 연결표에서 빼서 옛 소켓의 종료 처리는 아무것도 알리지 않는다(D-118 2)
                assertNoDisconnectOf(chulsuSocket, younghee);
            }
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 세션 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션에 붙은 상대의 시작 · 끊김이 방 채널을 건너 온다")
        void statusCrossesInstances() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(20, 0), DISTANCE, startedMinuteAgo());

            try (RunningWebSocket chulsuSocket = connectOn(sessionDirectUrl(), chulsu)) {
                start(chulsuSocket, room);

                // when
                try (RunningWebSocket youngheeSocket = connectOn(secondSessionDirectUrl(), younghee)) {
                    start(youngheeSocket, room);

                    // then
                    awaitProgress(chulsuSocket, younghee, "RUNNING");
                }

                // then
                awaitProgress(chulsuSocket, younghee, "DISCONNECTED");
            }
        }

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션으로 다시 붙어 옛 연결이 닫혀도 상대는 DISCONNECTED를 받지 않는다")
        void crossInstanceSupersedeDoesNotSpreadDisconnect() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(21, 0), DISTANCE, startedMinuteAgo());

            try (RunningWebSocket chulsuSocket = connectOn(sessionDirectUrl(), chulsu);
                 RunningWebSocket oldSocket = connectOn(sessionDirectUrl(), younghee)) {
                start(chulsuSocket, room);
                start(oldSocket, room);
                awaitProgress(chulsuSocket, younghee, "RUNNING");

                // when - 영희가 두 번째 세션으로 옮긴다
                try (RunningWebSocket newSocket = connectOn(secondSessionDirectUrl(), younghee)) {
                    start(newSocket, room);
                    assertThat(oldSocket.awaitClosed(CLOSE_TIMEOUT)).isEqualTo(4001);

                    // then - 메인에서는 옛 서버가 늦게 끊김을 퍼뜨렸다. 세션은 닫기 전에 빼서 퍼뜨리지 않는다(D-118 2)
                    assertNoDisconnectOf(chulsuSocket, younghee);
                }
            }
        }

        private RunningWebSocket connectOn(String sessionBaseUrl, TestUser user) {
            return connectSessionRunningWebSocketOn(sessionBaseUrl, user.accessToken());
        }
    }

    // RUNNING_STARTED의 data를 돌려준다
    private static Map<String, Object> start(RunningWebSocket socket, long room) {
        socket.send("RUNNING_START", Map.of("runningRoomId", room));
        return data(socket.await("RUNNING_STARTED"));
    }

    private static String statusOf(Map<String, Object> started, TestUser user) {
        return (String) playerOf(started, user).get("status");
    }

    private static Map<?, ?> playerOf(Map<String, Object> started, TestUser user) {
        return ((List<?>) started.get("players")).stream()
                .map(player -> (Map<?, ?>) player)
                .filter(player -> user.userId().equals(player.get("userId")))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("스냅샷에 참가자가 없습니다: " + user.userId()));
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
                assertThat(((Number) progress.get("targetDistanceMeters")).intValue()).isEqualTo(DISTANCE);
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }
}
