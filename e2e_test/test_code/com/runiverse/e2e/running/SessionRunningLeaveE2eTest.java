package com.runiverse.e2e.running;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.RunningWebSocket;
import com.runiverse.e2e.SessionEngineOnly;
import com.runiverse.e2e.SseStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 확정 뒤 이탈(D-123) — 앱은 러닝 WS로 RUNNING_LEAVE를 보내고 RUNNING_LEFT를 받는다. 시작하지 않은 참가만 나가고,
// 남은 사람은 RUNNING_MEMBERS_UPDATED를 받는다. 결과는 아웃박스 → CDC로 메인에 반영된다(참가 상태 · 쿨다운 · 방 닫기).
// 두 사람 방은 메인 매칭으로 만들고 확정만 Kafka에 직접 넣는다(E2eTestSupport.openPairRoomOnSession)
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 확정 뒤 이탈 E2E 테스트")
class SessionRunningLeaveE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(14);
    private static final int DISTANCE = 3000;
    private static final Duration MEMBERS_TIMEOUT = Duration.ofSeconds(10);
    // 아웃박스 → CDC → Kafka를 건너 메인에 반영되기까지 — 두 이벤트의 도착 순서는 보장되지 않아 한꺼번에 모은다
    private static final Duration MAIN_APPLY_WINDOW = Duration.ofSeconds(15);

    @Test
    @DisplayName("[같은 인스턴스] 대기 중 나가면 RUNNING_LEFT를 받고, 상대는 한 명 남은 RUNNING_MEMBERS_UPDATED를 받으며, 메인에 제재 이탈 · 쿨다운이 반영되고 다시 대기할 수 없다")
    void leavesWhileWaiting() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startsInHalfHour());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            waitOn(chulsuSocket, room);
            waitOn(youngheeSocket, room);

            // when
            youngheeSocket.send("RUNNING_LEAVE", Map.of("runningRoomId", room));

            // then - 본인은 빈 ack, 상대는 남은 사람 목록
            assertThat(youngheeSocket.await("RUNNING_LEFT")).containsEntry("data", Map.of());
            assertThat(players(data(chulsuSocket.await("RUNNING_MEMBERS_UPDATED", MEMBERS_TIMEOUT))))
                    .extracting(player -> (String) player.get("userId"))
                    .containsExactly(chulsu.userId());
            // 2인 매칭 방을 깬 이탈이라 제재가 붙고 인원이 준다. 방은 철수가 남아 열려 있다
            assertThat(playerRow(room, younghee)).isEqualTo("MATCHED_LEFT_PENALTY|LEFT_AFTER_CONFIRM|true");
            assertThat(queryRunningDb("SELECT status || '|' || current_player_count FROM running_rooms "
                    + "WHERE running_room_id = " + room)).containsExactly("MATCHED|1");
            assertThat(awaitMainDb(mainPlayerState(room, younghee),
                    rows -> rows.equals(List.of("MATCHED_LEFT_PENALTY|true"))))
                    .as("결과가 메인에 반영되지 않았다 — 메인 보관 표(inbox_archived_events)를 본다")
                    .containsExactly("MATCHED_LEFT_PENALTY|true");
            assertThat(Long.parseLong(mainRedisCommand("PTTL", "match:cooldown:" + younghee.userId()).trim()))
                    .isPositive();

            // when - 나간 사람이 다시 대기 입장한다
            youngheeSocket.send("RUNNING_WAIT", Map.of("runningRoomId", room));

            // then - 참가가 끝나 돌아오지 못한다
            Map<String, Object> error = youngheeSocket.awaitErrorPayload();
            assertThat(error.get("code")).isEqualTo("NOT_ROOM_PLAYER");
            assertThat(error.get("sourceType")).isEqualTo("RUNNING_WAIT");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 확정 뒤 나가면 메인이 남은 참가자의 매칭 스트림으로 나갔다는 채팅 줄과 나간 사람이 빠진 참가자 목록을 보낸다")
    void leaveReachesRemainingMatchStream() {
        // given - 확정을 Kafka에 직접 넣어 메인 방은 모집 중이다, 실제처럼 확정 상태로 맞춘다
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(21, 0), DISTANCE, startsInHalfHour());
        executeMainDb("UPDATE running_rooms SET status = 'MATCHED' WHERE running_room_id = " + room);

        try (SseStream chulsuStream = openMatchStream(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            assertThat(players(chulsuStream.await("MATCH_ROOM_ENTRANCE"))).hasSize(2);
            waitOn(youngheeSocket, room);

            // when
            youngheeSocket.send("RUNNING_LEAVE", Map.of("runningRoomId", room));

            // then
            youngheeSocket.await("RUNNING_LEFT");
            List<Map<String, Object>> events = chulsuStream.drainFor(MAIN_APPLY_WINDOW);
            assertThat(events).as("나갔다 줄")
                    .filteredOn(event -> "ROOM_CHAT_SENT".equals(event.get("event")))
                    .extracting(event -> data(event).get("type"))
                    .containsExactly("LEFT");
            assertThat(events).as("줄어든 참가자 목록")
                    .filteredOn(event -> "MATCH_ROOM_UPDATED".equals(event.get("event")))
                    .hasSize(1)
                    .allSatisfy(event -> assertThat(players(data(event)))
                            .extracting(player -> (String) player.get("userId"))
                            .containsExactly(chulsu.userId()));
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 이미 뛰기 시작했으면 RUNNING_LEAVE_UNAVAILABLE로 거절되고 계속 달린다")
    void runnerCannotLeave() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startedMinuteAgo());

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken())) {
            chulsuSocket.send("RUNNING_START", Map.of("runningRoomId", room));
            chulsuSocket.await("RUNNING_STARTED");

            // when
            chulsuSocket.send("RUNNING_LEAVE", Map.of("runningRoomId", room));

            // then - 그만두려면 끝내기(forced=true)를 보낸다
            Map<String, Object> error = chulsuSocket.awaitErrorPayload();
            assertThat(error.get("code")).isEqualTo("RUNNING_LEAVE_UNAVAILABLE");
            assertThat(error.get("sourceType")).isEqualTo("RUNNING_LEAVE");
            assertThat(playerRow(room, chulsu)).isEqualTo("RUNNING||false");
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 시작하지 않은 혼자 달리기에서 나가면 방이 CANCELLED로 닫히고, 메인에 반영된 뒤 새 혼자 달리기를 열 수 있다")
    void leavesSoloBeforeStart() {
        // given
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);

        try (RunningWebSocket socket = connectSessionRunningWebSocket(runner.accessToken())) {
            // when
            socket.send("RUNNING_LEAVE", Map.of("runningRoomId", room));

            // then - 혼자라 제재가 없고 인원이 0이 되어 방이 닫힌다
            socket.await("RUNNING_LEFT");
            assertThat(playerRow(room, runner)).isEqualTo("MATCHED_LEFT_NO_PENALTY|LEFT_AFTER_CONFIRM|false");
            assertThat(queryRunningDb("SELECT status || '|' || current_player_count || '|' || (close_at IS NOT NULL) "
                    + "FROM running_rooms WHERE running_room_id = " + room)).containsExactly("CANCELLED|0|true");
            assertThat(awaitMainDb("SELECT status FROM running_rooms WHERE running_room_id = " + room,
                    rows -> rows.equals(List.of("CANCELLED")))).containsExactly("CANCELLED");
        }

        // then - 진행 중인 참가가 풀려 다음 러닝이 막히지 않는다
        assertThat(openSoloRoomOnSession(runner)).isNotEqualTo(room);
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 세션 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션에 대기 입장한 상대도 방 채널을 건너 RUNNING_MEMBERS_UPDATED를 받는다")
        void membersCrossInstances() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(20, 0), DISTANCE, startsInHalfHour());

            try (RunningWebSocket chulsuSocket =
                         connectSessionRunningWebSocketOn(sessionDirectUrl(), chulsu.accessToken());
                 RunningWebSocket youngheeSocket =
                         connectSessionRunningWebSocketOn(secondSessionDirectUrl(), younghee.accessToken())) {
                waitOn(chulsuSocket, room);
                waitOn(youngheeSocket, room);

                // when - 이탈은 영희 쪽 인스턴스에서 확정된다
                youngheeSocket.send("RUNNING_LEAVE", Map.of("runningRoomId", room));
                youngheeSocket.await("RUNNING_LEFT");

                // then
                assertThat(players(data(chulsuSocket.await("RUNNING_MEMBERS_UPDATED", MEMBERS_TIMEOUT))))
                        .extracting(player -> (String) player.get("userId"))
                        .containsExactly(chulsu.userId());
            }
        }
    }

    private static OffsetDateTime startsInHalfHour() {
        return OffsetDateTime.now(ZoneOffset.ofHours(9)).plusMinutes(30);
    }

    private static void waitOn(RunningWebSocket socket, long room) {
        socket.send("RUNNING_WAIT", Map.of("runningRoomId", room));
        socket.await("RUNNING_WAITING");
    }

    // 상태 | 끝난 이유 | 쿨다운이 있는가
    private String playerRow(long room, TestUser user) {
        List<String> rows = queryRunningDb("SELECT status || '|' || coalesce(end_reason, '') || '|' "
                + "|| (cooldown_until IS NOT NULL) FROM running_players WHERE running_room_id = " + room
                + " AND user_id = '" + user.userId() + "'");
        assertThat(rows).hasSize(1);
        return rows.getFirst();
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> players(Map<String, Object> waiting) {
        return (List<Map<String, Object>>) waiting.get("players");
    }
}
