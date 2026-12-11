package com.runiverse.e2e.running;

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
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

// 탈퇴 정리(D-89 · D-93) — 세션 쪽 단계. 메인 접수(12-4)를 거치지 않고 정리 요청(14-5)을 Kafka에 직접 넣고,
// 세션이 참가를 정산해 정리 완료(14-6)를 러닝 DB 아웃박스에 쓰는 것 · 그 사용자의 러닝 연결이 닫히는 것을 본다.
// 메인이 정리 완료를 받아 지우는 것은 SessionAccountDeletionE2eTest가 본다 — 여기서는 메인 진행표에 saga만 맞춰 둔다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 탈퇴 정리 E2E 테스트")
class SessionAccountCleanupE2eTest extends E2eTestSupport {

    private static final String REQUESTED = "account-cleanup.requested/requested";
    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(15);
    private static final int DISTANCE = 3000;
    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Test
    @DisplayName("[같은 인스턴스] 대기 중인 참가는 탈퇴 정산 이탈로 끝나 정리 완료에 실리고, 그 연결은 닫히며 상대는 한 명 남은 RUNNING_MEMBERS_UPDATED를 받는다")
    void leavesWaitingPlayer() {
        // given
        TestUser chulsu = signUpAndOnboard();
        TestUser younghee = signUpAndOnboard();
        long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(18, 0), DISTANCE, startsInHalfHour());
        String saga = UUID.randomUUID().toString();

        try (RunningWebSocket chulsuSocket = connectSessionRunningWebSocket(chulsu.accessToken());
             RunningWebSocket youngheeSocket = connectSessionRunningWebSocket(younghee.accessToken())) {
            waitOn(chulsuSocket, room);
            waitOn(youngheeSocket, room);

            // when
            requestCleanup(saga, younghee);

            // then - 탈퇴자의 연결은 정상 종료로 닫히고, 상대 화면에서 빠진다
            assertThat(youngheeSocket.awaitClosed(TIMEOUT)).isEqualTo(1000);
            assertThat(players(data(chulsuSocket.await("RUNNING_MEMBERS_UPDATED", TIMEOUT))))
                    .extracting(player -> (String) player.get("userId"))
                    .containsExactly(chulsu.userId());
        }
        // 2인 매칭 방을 깬 이탈이라 제재 상태지만 쿨다운은 없다 — 곧 지워질 사용자다
        assertThat(playerRow(room, younghee)).isEqualTo("MATCHED_LEFT_PENALTY|ACCOUNT_DELETION|false");
        assertThat(queryRunningDb("SELECT status || '|' || current_player_count FROM running_rooms "
                + "WHERE running_room_id = " + room)).containsExactly("MATCHED|1");
        assertThat(awaitCompleted(saga, 1)).containsExactly(
                younghee.userId() + "|" + room + "|MATCHED_LEFT_PENALTY|ACCOUNT_DELETION|IN_PROGRESS");
    }

    @Test
    @DisplayName("[같은 인스턴스] 뛰던 참가는 끝내기와 같은 길로 확정되고 결과는 참가자 결과가 아니라 정리 완료에만 실린다")
    void settlesRunner() {
        // given - 혼자 달리기를 시작했다
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);
        String saga = UUID.randomUUID().toString();

        try (RunningWebSocket socket = connectSessionRunningWebSocket(runner.accessToken())) {
            socket.send("RUNNING_START", Map.of("runningRoomId", room));
            socket.await("RUNNING_STARTED");

            // when
            requestCleanup(saga, runner);

            // then
            assertThat(socket.awaitClosed(TIMEOUT)).isEqualTo(1000);
        }
        // 목표 없는 혼자 달리기는 끝낸 것이 곧 완주다. 좌표가 없어 기록 없이 방이 취소로 닫힌다
        assertThat(awaitCompleted(saga, 1)).containsExactly(
                runner.userId() + "|" + room + "|COMPLETED|ACCOUNT_DELETION|CANCELLED");
        assertThat(playerRow(room, runner)).isEqualTo("COMPLETED|ACCOUNT_DELETION|false");
        assertThat(queryRunningDb("SELECT count(*) FROM outbox_events WHERE topic = 'test.running-room.result' "
                + "AND aggregate_id = '" + room + "'")).containsExactly("0");
    }

    @Test
    @DisplayName("[같은 인스턴스] 정리할 참가가 없으면 결과 없는 정리 완료를 쓰고, 같은 saga가 다시 와도 다시 답하며, 같은 메시지는 한 번만 처리한다")
    void completesWithoutParticipation() {
        // given
        TestUser user = signUpAndOnboard();
        String saga = UUID.randomUUID().toString();
        String eventId = UUID.randomUUID().toString();

        // when - 같은 메시지를 두 번 받는다(최소 한 번 전달)
        requestCleanup(saga, user, eventId);
        requestCleanup(saga, user, eventId);

        // then
        assertThat(awaitCompleted(saga, 1)).containsExactly(user.userId() + "||||");

        // when - 메인이 같은 saga로 다시 보낸다(헤더 id는 새것)
        requestCleanup(saga, user);

        // then - 지금 상태로 다시 정리해 다시 답한다(D-93). 같은 사용자라 한 파티션에서 차례로 처리된다 —
        // 두 번째로 받은 같은 메시지를 처리했다면 이 둘 말고 한 줄이 더 생긴다. 늦게 쓰일 줄까지 잠시 더 본다
        awaitCompleted(saga, 2);
        settle();
        assertThat(awaitCompleted(saga, 2)).containsExactly(user.userId() + "||||", user.userId() + "||||");
        // 메인은 첫 완료로 계정을 지우고 saga를 끝냈다. 늦게 온 두 번째 완료는 '이미 끝난 saga'로 건너뛰어 보관하지 않는다
        awaitAccountDeleted(user);
        assertThat(queryMainDb("SELECT count(*) FROM inbox_archived_events WHERE topic = 'test.account-cleanup.completed' "
                + "AND message_key = '" + user.userId() + "'")).containsExactly("0");
    }

    private static void settle() {
        try {
            Thread.sleep(Duration.ofSeconds(3).toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("대기가 중단되었습니다", e);
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 세션 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 정리 요청을 어느 인스턴스가 받아도 두 세션에 나뉘어 붙은 탈퇴자의 연결이 닫히고 상대는 멤버 변화를 받는다")
        void closesConnectionOnOtherInstance() {
            // given
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            long room = openPairRoomOnSession(chulsu, younghee, SLOT_DATE.atTime(19, 0), DISTANCE, startsInHalfHour());
            String saga = UUID.randomUUID().toString();

            try (RunningWebSocket chulsuSocket =
                         connectSessionRunningWebSocketOn(sessionDirectUrl(), chulsu.accessToken());
                 RunningWebSocket youngheeSocket =
                         connectSessionRunningWebSocketOn(secondSessionDirectUrl(), younghee.accessToken())) {
                waitOn(chulsuSocket, room);
                waitOn(youngheeSocket, room);

                // when
                requestCleanup(saga, younghee);

                // then
                assertThat(youngheeSocket.awaitClosed(TIMEOUT)).isEqualTo(1000);
                assertThat(players(data(chulsuSocket.await("RUNNING_MEMBERS_UPDATED", TIMEOUT))))
                        .extracting(player -> (String) player.get("userId"))
                        .containsExactly(chulsu.userId());
            }
            assertThat(awaitCompleted(saga, 1)).hasSize(1);
        }
    }

    private void requestCleanup(String saga, TestUser user) {
        requestCleanup(saga, user, UUID.randomUUID().toString());
    }

    // 계약 픽스처(14-5)에 saga · 사용자만 바꿔 넣는다 — key는 사용자다. 메인이 saga를 연 뒤에 요청이 나가는 실제 흐름처럼
    // 메인 진행표에도 같은 saga를 넣어 둔다 — 없으면 메인이 세션의 정리 완료(14-6)를 'saga가 없다'로 보관한다(D-126).
    // 다시 보낼 시각은 앱 시각(KST)으로 1시간 뒤라 테스트 동안 다시 보내기가 끼지 않는다. 같은 saga를 다시 넣으면 그대로 둔다
    private void requestCleanup(String saga, TestUser user, String eventId) {
        executeMainDb("""
                INSERT INTO saga_instances (saga_id, saga_type, target_id, state, attempts, next_retry_at,
                                            last_error, created_at, updated_at)
                VALUES ('%1$s'::uuid, 'ACCOUNT_DELETION', '%2$s', 'PENDING', 1,
                        (now() AT TIME ZONE 'Asia/Seoul') + interval '1 hour', NULL,
                        now() AT TIME ZONE 'Asia/Seoul', now() AT TIME ZONE 'Asia/Seoul')
                ON CONFLICT DO NOTHING;
                """.formatted(saga, user.userId()));
        ObjectNode body = contractValue(REQUESTED);
        body.put("saga_id", saga);
        body.put("user_id", user.userId());
        body.put("requested_at", OffsetDateTime.now(ZoneOffset.ofHours(9)).withNano(0).toString());
        produceToKafka(contractTopic(REQUESTED), user.userId(), eventId, body);
    }

    // 사용자 | 방 | 최종 상태 | 끝난 이유 | 방 상태 — 결과가 없으면 뒤 네 칸이 비어 있다. 쓴 순서대로
    private List<String> awaitCompleted(String saga, int count) {
        return awaitRunningDb("""
                SELECT aggregate_id || '|' || coalesce(payload->'result'->>'running_room_id', '')
                    || '|' || coalesce(payload->'result'->>'final_status', '')
                    || '|' || coalesce(payload->'result'->>'end_reason', '')
                    || '|' || coalesce(payload->'result'->'room'->>'status', '')
                FROM outbox_events
                WHERE topic = 'test.account-cleanup.completed' AND payload->>'saga_id' = '%s'
                ORDER BY created_at, outbox_event_id
                """.formatted(saga), rows -> rows.size() >= count);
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

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> players(Map<String, Object> waiting) {
        return (List<Map<String, Object>>) waiting.get("players");
    }
}
