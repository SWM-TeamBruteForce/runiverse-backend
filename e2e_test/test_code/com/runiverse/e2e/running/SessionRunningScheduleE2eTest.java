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

// 세션 예약(M3 예약 7-2) — 방 확정이 건 RUNNING_READY · RUNNING_START를 세션이 제 시각에 돌린다.
// 곧 시작 통지는 대기 입장한 연결이 러닝 WS로 받고(D-122), 시작 시각이 지나면 아무도 시작 메시지를 보내지 않아도
// 방이 STARTED가 된다(참가자는 JOINED 그대로). 확정은 메인 매칭으로 만들고 시각만 가까이 당긴다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 예약 E2E 테스트")
class SessionRunningScheduleE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(12);
    private static final int DISTANCE = 3000;
    // 통지는 시작 - running.ready-offset(10초)이다. 방 확정이 Kafka를 건너는 시간까지 넉넉히 둔다
    private static final Duration STARTS_IN = Duration.ofSeconds(20);
    private static final Duration READY_TIMEOUT = Duration.ofSeconds(25);
    private static final long READY_OFFSET_MS = 10_000;
    // READY 뒤 두 번째 통지가 오지 않는지 보는 시간 — 두 인스턴스의 타이머가 같은 예약을 겨루면 몇 ms 안에 온다
    private static final Duration QUIET_WINDOW = Duration.ofSeconds(3);

    @Test
    @DisplayName("[같은 인스턴스] 대기 입장한 두 사람이 RUNNING_READY를 한 번만 받고, 시작 시각이 지나면 방만 STARTED가 된다")
    void readyThenRoomStarts() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        OffsetDateTime startAt = startsSoon();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startAt);

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            waitOn(chulsuSocket, room);
            waitOn(youngheeSocket, room);

            // when - 예약이 시작 10초 전에 깬다

            // then - 매칭 SSE와 같은 data, 남은 시간은 보내는 순간 기준이다
            assertReady(chulsuSocket, room, startAt);
            assertReady(youngheeSocket, room, startAt);
            assertThat(awaitRunningDb(roomStatus(room), rows -> rows.equals(List.of("STARTED"))))
                    .containsExactly("STARTED");
            assertThat(queryRunningDb("SELECT status FROM running_players WHERE running_room_id = " + room))
                    .containsOnly("JOINED");
            assertNoSecondReady(chulsuSocket, QUIET_WINDOW);
            assertNoSecondReady(youngheeSocket, Duration.ofMillis(100));
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 세션 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션에 대기 입장한 사람도 방 채널을 건너 RUNNING_READY를 한 번만 받는다")
        void readyCrossesInstances() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            OffsetDateTime startAt = startsSoon();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startAt);

            try (RunningWebSocket chulsuSocket =
                         connectSessionRunningWebSocketOn(sessionDirectUrl(), chulsu.accessToken());
                 RunningWebSocket youngheeSocket =
                         connectSessionRunningWebSocketOn(secondSessionDirectUrl(), younghee.accessToken())) {
                waitOn(chulsuSocket, room);
                waitOn(youngheeSocket, room);

                // then - 예약은 한 인스턴스에서만 돈다(행 잠금). 다른 인스턴스는 방 채널로 받는다.
                // 두 세션 모두 타이머를 들고 겨룬다 — 시작까지 지켜본 뒤에도 READY는 한 번이다
                assertReady(chulsuSocket, room, startAt);
                assertReady(youngheeSocket, room, startAt);
                assertThat(awaitRunningDb(roomStatus(room), rows -> rows.equals(List.of("STARTED"))))
                        .containsExactly("STARTED");
                assertNoSecondReady(chulsuSocket, QUIET_WINDOW);
                assertNoSecondReady(youngheeSocket, Duration.ofMillis(100));
            }
        }
    }

    private static OffsetDateTime startsSoon() {
        return OffsetDateTime.now(ZoneOffset.ofHours(9)).plus(STARTS_IN).truncatedTo(ChronoUnit.SECONDS);
    }

    private static void waitOn(RunningWebSocket socket, long room) {
        socket.send("RUNNING_WAIT", Map.of("runningRoomId", room));
        socket.await("RUNNING_WAITING");
    }

    private static void assertReady(RunningWebSocket socket, long room, OffsetDateTime startAt) {
        Map<String, Object> ready = data(socket.await("RUNNING_READY", READY_TIMEOUT));
        assertThat(((Number) ready.get("runningRoomId")).longValue()).isEqualTo(room);
        assertThat(ready.get("scheduledStartAt"))
                .isEqualTo(startAt.toLocalDateTime().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        assertThat(((Number) ready.get("startsInMs")).longValue()).isBetween(0L, READY_OFFSET_MS);
    }

    // READY 뒤 쌓인 것과 그 뒤 window 동안 온 것을 본다 — 소켓이 닫히면 drainFor가 일찍 끝나므로 닫힘도 없어야 한다.
    // 방이 STARTED면 READY 예약이 다시 돌아도 내지 않는다(NotifyRunningReadyHandler) — 두 번째 READY는 겨룸에서만 온다
    private static void assertNoSecondReady(RunningWebSocket socket, Duration window) {
        assertThat(socket.drainFor(window))
                .extracting(message -> message.get("event"))
                .doesNotContain("RUNNING_READY", RunningWebSocket.CLOSED_EVENT);
    }

    private static String roomStatus(long room) {
        return "SELECT status FROM running_rooms WHERE running_room_id = " + room;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }
}
