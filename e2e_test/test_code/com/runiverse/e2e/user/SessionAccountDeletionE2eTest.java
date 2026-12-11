package com.runiverse.e2e.user;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.RunningWebSocket;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

// 세션 엔진의 탈퇴 saga(D-89 · D-125) — 메인 쪽 끝까지. 접수(12-4) → 정리 요청(14-5) → 세션 정산 → 정리 완료(14-6) →
// 메인이 결과를 반영하고 계정을 지운다. 세션 쪽 정산 자체는 SessionAccountCleanupE2eTest가 본다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 엔진 탈퇴 E2E 테스트")
class SessionAccountDeletionE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    // 앱은 KST 벽시계로 시각을 저장한다 — DB 세션 시간대와 상관없이 같은 기준으로 넣는다
    private static final String APP_NOW = "(now() AT TIME ZONE 'Asia/Seoul')";
    // 기록으로 남으려면 100m · 60초 이상이어야 한다 — 5m씩 2초 간격 61점이면 300m · 120초다
    private static final int POINTS = 61;
    private static final double METERS_PER_STEP = 5.0;
    private static final double METERS_PER_LATITUDE_DEGREE = 111_320.0;
    private static final double START_LATITUDE = 37.5665;
    private static final double START_LONGITUDE = 126.9780;

    // 방 시작 뒤 · 지금 앞에 좌표가 놓이게 한다
    private final LocalDateTime trackStartAt = LocalDateTime.now(APP_ZONE).minusSeconds(150);

    @Test
    @DisplayName("세션에서 뛰던 사람이 탈퇴하면 러닝이 기록으로 확정되어 메인에 사본이 남고, 그 뒤에 계정이 지워진다")
    void settlesRunningThenDeletes() {
        // given - 혼자 달리기를 시작해 기록이 될 만큼 좌표를 보냈다
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);

        try (RunningWebSocket socket = connectSessionRunningWebSocket(runner.accessToken())) {
            socket.send("RUNNING_START", Map.of("runningRoomId", room));
            socket.await("RUNNING_STARTED");
            sendTrack(socket);
            // 좌표에는 ack가 없다 — 같은 연결은 차례로 처리되니 헬스체크 응답으로 처리 완료를 기다린다
            socket.send("HEALTH_CHECK", Map.of());
            socket.await("HEALTH_CHECKED");

            // when
            assertThat(delete("/users/me", runner.accessToken()).status()).isEqualTo(204);

            // then - 세션이 정리하며 그 연결을 정상 종료로 닫는다
            assertThat(socket.awaitClosed(TIMEOUT)).isEqualTo(1000);
        }
        awaitAccountDeleted(runner);
        // 결과는 정리 완료에만 실려 메인이 사본을 남긴 뒤 계정을 지웠다 — 사본은 사용자와 함께 지우지 않는다
        assertThat(queryMainDb("SELECT count(*) FROM running_records WHERE running_room_id = " + room
                + " AND user_id = '" + runner.userId() + "'")).containsExactly("1");
        // 세션 답이 다시 보내기 기준(E2E 5초)보다 늦으면 한 번 더 보냈을 수 있어 끝났는지만 본다
        assertThat(sagaRow(runner)).hasSize(1).first().asString().startsWith("COMPLETED|");
    }

    @Test
    @DisplayName("러닝이 없는 사람은 정리할 것 없이 바로 지워지고, 지워졌다는 사용자 변경(14-2)이 나간다")
    void deletesWithoutRunning() {
        // given
        TestUser user = signUpAndOnboard();

        // when
        deleteAccountAndAwait(user);

        // then
        assertThat(post("/auth/login",
                Map.of("email", user.email(), "password", user.password())).status()).isEqualTo(401);
        assertThat(queryMainDb("SELECT payload->>'deleted' || '|' || coalesce(payload->>'profile', 'null') "
                + "FROM outbox_events WHERE topic = 'test.user.changed' AND aggregate_id = '" + user.userId()
                + "' AND payload->>'deleted' = 'true'")).containsExactly("true|null");
    }

    @Test
    @DisplayName("탈퇴 처리 중인 사람은 비밀번호가 맞아도 로그인이 403으로 막힌다")
    void loginIsBlockedWhileDeleting() {
        // given - 처리 중은 순식간에 지나가므로 끝나지 않은 saga 줄을 직접 넣어 그 상태를 만든다.
        //         다시 보낼 시각은 1시간 뒤라 테스트 동안 다시 보내기가 집지 않는다
        TestUser user = signUpAndOnboard();
        String saga = UUID.randomUUID().toString();
        executeMainDb("""
                INSERT INTO saga_instances (saga_id, saga_type, target_id, state, attempts, next_retry_at,
                                            last_error, created_at, updated_at)
                VALUES ('%s'::uuid, 'ACCOUNT_DELETION', '%s', 'PENDING', 1, %s + interval '1 hour',
                        NULL, %s, %s);
                """.formatted(saga, user.userId(), APP_NOW, APP_NOW, APP_NOW));

        try {
            // when
            Response login = post("/auth/login", Map.of("email", user.email(), "password", user.password()));

            // then
            assertThat(login.status()).isEqualTo(403);
            assertThat(login.text("code")).isEqualTo("ACCOUNT_DELETION_IN_PROGRESS");
            // 비밀번호가 틀리면 처리 중인지 드러내지 않는다
            assertThat(post("/auth/login", Map.of("email", user.email(), "password", "wrong-password1!"))
                    .status()).isEqualTo(401);
        } finally {
            executeMainDb("DELETE FROM saga_instances WHERE saga_id = '" + saga + "'::uuid");
        }
    }

    @Test
    @DisplayName("세션이 답하지 않은 채 다시 보낼 시각이 지난 탈퇴는 주기 작업이 같은 saga로 다시 보내 끝난다")
    void resendsDueSaga() {
        // given - 정리 요청을 한 번 쓰고 답을 못 받은 채 다시 보낼 시각이 지난 탈퇴(아웃박스 줄은 없다)
        TestUser user = signUpAndOnboard();
        String saga = UUID.randomUUID().toString();
        executeMainDb("""
                INSERT INTO saga_instances (saga_id, saga_type, target_id, state, attempts, next_retry_at,
                                            last_error, created_at, updated_at)
                VALUES ('%s'::uuid, 'ACCOUNT_DELETION', '%s', 'PENDING', 1, %s - interval '1 second',
                        NULL, %s - interval '1 minute', %s);
                """.formatted(saga, user.userId(), APP_NOW, APP_NOW, APP_NOW));

        // when - 주기 작업(E2E 1초)이 집어 다시 보내고, 세션이 정리할 것 없이 답한다

        // then - 다시 보낸 요청은 같은 saga ID다. 계정이 지워지고, 다시 쓴 요청 수만큼 시도가 늘었다 —
        //        세션 답이 다음 간격(10초)보다 늦으면 한 번 더 보낼 수 있어 횟수는 고정하지 않는다
        awaitAccountDeleted(user);
        List<String> row = sagaRow(user);
        assertThat(row).hasSize(1);
        String[] stateAndAttempts = row.getFirst().split("\\|");
        assertThat(stateAndAttempts[0]).isEqualTo("COMPLETED");
        int attempts = Integer.parseInt(stateAndAttempts[1]);
        assertThat(attempts).isGreaterThanOrEqualTo(2);
        assertThat(queryMainDb("SELECT count(*) FROM outbox_events WHERE topic = 'test.account-cleanup.requested' "
                + "AND payload->>'saga_id' = '" + saga + "'")).containsExactly(String.valueOf(attempts - 1));
    }

    @Test
    @DisplayName("혼자 달리기 방을 열자마자 탈퇴해도 결국 지워진다 — 방이 세션에 닿기 전이면 미룬 뒤 다시 보내기가 끝낸다")
    void deletesRightAfterOpeningSoloRoom() {
        // given - 방이 CDC로 세션에 닿기를 기다리지 않는다
        TestUser user = signUpAndOnboard();
        assertThat(post("/running-rooms/solo", Map.of(), user.accessToken()).status()).isEqualTo(201);

        // when & then - 계정이 지워지고 saga가 끝날 때까지 기다린다(끝까지 못 만나면 실패)
        deleteAccountAndAwait(user);
    }

    // 상태 | 정리 요청을 쓴 횟수
    private List<String> sagaRow(TestUser user) {
        return queryMainDb("SELECT state || '|' || attempts FROM saga_instances WHERE saga_type = 'ACCOUNT_DELETION' "
                + "AND target_id = '" + user.userId() + "'");
    }

    // 북쪽으로 5m씩 2초 간격
    private void sendTrack(RunningWebSocket socket) {
        List<Map<String, Object>> batch = new ArrayList<>();
        for (int sequence = 0; sequence < POINTS; sequence++) {
            Map<String, Object> point = new HashMap<>();
            point.put("sequence", sequence);
            point.put("latitude", START_LATITUDE + sequence * METERS_PER_STEP / METERS_PER_LATITUDE_DEGREE);
            point.put("longitude", START_LONGITUDE);
            point.put("accuracyMeters", 5.0);
            point.put("currentPaceSecondsPerKm", 400);
            point.put("pauseSegment", 0);
            point.put("recordedAt", trackStartAt.plusSeconds(sequence * 2L).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
            batch.add(point);
        }
        socket.send("RUNNING_LOCATION_UPDATE", Map.of("locations", batch));
    }
}
