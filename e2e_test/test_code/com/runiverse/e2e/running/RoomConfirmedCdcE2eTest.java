package com.runiverse.e2e.running;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 메인 아웃박스 → Debezium → Kafka → 세션 구독 → 러닝 DB 한 바퀴(M2).
// run-e2e.sh가 엔진 스위치를 SESSION으로 켜고 커넥터가 RUNNING인 것까지 확인한 뒤 돈다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 방 확정 · 사용자 변경 CDC E2E 테스트")
class RoomConfirmedCdcE2eTest extends E2eTestSupport {

    @Test
    @DisplayName("혼자 달리기 방을 만들면 세션 DB에 같은 번호의 방과 참가자가 생긴다")
    void soloRoomReachesSession() {
        // given
        TestUser user = signUpAndOnboard();

        // when - 혼자 달리기는 만드는 순간이 곧 확정이다
        Response opened = post("/running-rooms/solo", Map.of(), user.accessToken());
        assertThat(opened.status()).isEqualTo(201);
        long runningRoomId = opened.number("runningRoomId");

        // then - 세션은 메인이 매긴 방 번호를 그대로 키로 쓴다
        List<String> room = awaitRunningDb("""
                SELECT type, status, max_player_count, current_player_count,
                       matching_closed_at IS NULL, force_finish_at IS NULL, target_distance IS NULL
                FROM running_rooms WHERE running_room_id = %d
                """.formatted(runningRoomId), rows -> !rows.isEmpty());
        assertThat(room).containsExactly("SOLO|MATCHED|1|1|t|t|t");

        List<String> players = queryRunningDb("""
                SELECT user_id, nickname, weight_kg, profile_image_key IS NULL
                FROM running_players WHERE running_room_id = %d
                """.formatted(runningRoomId));
        assertThat(players).containsExactly("%s|%s|68.5|t".formatted(user.userId(), user.nickname()));
    }

    @Test
    @DisplayName("세션은 받은 방 확정을 지표로 센다 — 처리하면 성공")
    void roomConfirmedIsCountedInSessionMetrics() {
        // given
        Map<String, String> success = Map.of("domain", "running", "event", "running-room.confirmed",
                "result", "success", "reason", "none");
        double before = sessionMetric("runiverse_kafka_messages_total", success);
        TestUser user = signUpAndOnboard();

        // when
        assertThat(post("/running-rooms/solo", Map.of(), user.accessToken()).status()).isEqualTo(201);

        // then
        assertThat(awaitMetricAbove(() -> sessionMetric("runiverse_kafka_messages_total", success), before))
                .isGreaterThan(before);
    }

    @Test
    @DisplayName("세션은 방 확정 받기 지연을 타이머로 잰다 — 처리하면 성공 표본이 는다")
    void roomConfirmedLagIsTimedInSession() {
        // given
        Map<String, String> success = Map.of("result", "success");
        double before = sessionMetric("runiverse_running_room_confirmed_lag_seconds_count", success);
        TestUser user = signUpAndOnboard();

        // when
        assertThat(post("/running-rooms/solo", Map.of(), user.accessToken()).status()).isEqualTo(201);

        // then - 레코드 시각(메인 커넥터가 처리한 때)부터 세션 커밋까지를 잰다(D-129)
        assertThat(awaitMetricAbove(
                () -> sessionMetric("runiverse_running_room_confirmed_lag_seconds_count", success), before))
                .isGreaterThan(before);
    }

    @Test
    @DisplayName("메인은 커넥터 heartbeat 나이를 게이지로 낸다 — 커넥터가 돌면 3분보다 작다")
    void mainExposesConnectorHeartbeatAge() {
        // when - 커넥터는 E2E에서 10초마다(운영 1분) cdc_heartbeats에 쓰고, 메인은 E2E에서 1초마다 잰다(D-129)
        double age = awaitHeartbeatAge();

        // then
        assertThat(age).isFinite().isBetween(0.0, 180.0);
    }

    // 첫 재기 전에는 NaN, 커넥터가 첫 heartbeat를 쓰기 전에는 +Inf라 값이 나올 때까지 기다린다(E2E 커넥터 간격 10초).
    // 인스턴스마다 같은 표를 재는 게이지라 더하지 않고 알람처럼 가장 큰 값을 본다(NaN이 섞이면 NaN)
    private static double heartbeatAge() {
        return mainMetricPerInstance("runiverse_cdc_heartbeat_age_seconds", Map.of()).stream()
                .reduce(Double.NEGATIVE_INFINITY, Math::max);
    }

    private static double awaitHeartbeatAge() {
        long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        double age = heartbeatAge();
        while (!(age >= 0 && age < 180) && System.nanoTime() < deadline) {
            try {
                Thread.sleep(1_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("heartbeat 나이를 기다리다 중단됨", e);
            }
            age = heartbeatAge();
        }
        return age;
    }

    @Test
    @DisplayName("세션이 맡은 혼자 달리기 방은 메인에서 나갈 수 없다 — 409 MATCH_LEAVE_UNAVAILABLE, 신청은 그대로다")
    void sessionRoomCannotBeLeftOnMain() {
        // given - E2E는 엔진 스위치가 세션이라 혼자 달리기는 만들자마자 세션이 맡는다(D-113)
        TestUser user = signUpAndOnboard();
        assertThat(post("/running-rooms/solo", Map.of(), user.accessToken()).status()).isEqualTo(201);

        // when
        Response leave = post("/match-rooms/leave", null, user.accessToken());

        // then - 메인이 먼저 끝내면 세션이 보낼 결과가 반영되지 않는다
        assertThat(leave.status()).isEqualTo(409);
        assertThat(leave.text("code")).isEqualTo("MATCH_LEAVE_UNAVAILABLE");
        assertThat(get("/users/me/status", user.accessToken()).text("status")).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("확정된 방에 있는 동안 닉네임을 바꾸면 세션의 참가자 사본도 바뀐다")
    void nicknameChangeReachesSession() {
        // given - 방 확정이 세션에 닿은 뒤에 바꾼다. 두 토픽 사이에는 순서가 없다(D-97)
        TestUser user = signUpAndOnboard();
        long runningRoomId = post("/running-rooms/solo", Map.of(), user.accessToken()).number("runningRoomId");
        String playerNickname = "SELECT nickname FROM running_players WHERE running_room_id = %d"
                .formatted(runningRoomId);
        awaitRunningDb(playerNickname, rows -> !rows.isEmpty());

        // when
        String newNickname = uniqueNickname();
        assertThat(patch("/users/me/nickname", Map.of("nickname", newNickname), user.accessToken()).status())
                .isEqualTo(200);

        // then
        assertThat(awaitRunningDb(playerNickname, rows -> rows.equals(List.of(newNickname))))
                .containsExactly(newNickname);
    }
}
