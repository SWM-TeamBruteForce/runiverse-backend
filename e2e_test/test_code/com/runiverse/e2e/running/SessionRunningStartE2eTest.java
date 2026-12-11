package com.runiverse.e2e.running;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.RunningWebSocket;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 세션 러닝 WS의 시작(M3 1 · 2단계) — 세션에 직접 붙는다. 방은 진짜 CDC로 세션에 닿은 혼자 달리기 방이다.
// 진행 · 콤보 · 사진 주소는 세션 Redis · S3가 붙는 다음 단계라 여기서는 DB 값만 본다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 러닝 시작 E2E 테스트")
class SessionRunningStartE2eTest extends E2eTestSupport {

    @Test
    @DisplayName("토큰 없이 세션 러닝 WS에 붙으면 핸드셰이크가 401로 막힌다")
    void handshakeRequiresToken() {
        assertThatThrownBy(() -> connectSessionRunningWebSocket(null))
                .isInstanceOf(RunningWebSocket.HandshakeFailedException.class)
                .hasMessageContaining("status=401");
    }

    @Test
    @DisplayName("세션이 아직 모르는 방이면 RUNNING_SESSION_UNAVAILABLE이고 아무것도 남기지 않는다")
    void unknownRoomIsUnavailable() {
        // given - 메인이 매기지 않은 큰 번호
        TestUser user = signUpAndOnboard();
        long unknownRoomId = 900_000_000L + (System.nanoTime() % 1_000_000L);

        // when
        Map<String, Object> error;
        try (RunningWebSocket socket = connectSessionRunningWebSocket(user.accessToken())) {
            socket.send("RUNNING_START", Map.of("runningRoomId", unknownRoomId));
            error = socket.awaitErrorPayload();
        }

        // then - 앱이 잠시 뒤 다시 보낸다(D-98)
        assertThat(error).containsEntry("code", "RUNNING_SESSION_UNAVAILABLE")
                .containsEntry("sourceType", "RUNNING_START");
        assertThat(queryRunningDb("SELECT 1 FROM running_rooms WHERE running_room_id = %d"
                .formatted(unknownRoomId))).isEmpty();
    }

    @Test
    @DisplayName("세션에 닿은 혼자 달리기 방에서 시작하면 RUNNING_STARTED를 받고 방 STARTED · 참가자 RUNNING이 된다")
    void startsSessionRoom() {
        // given
        TestUser user = signUpAndOnboard();
        long runningRoomId = openSoloRoomOnSession(user);

        // when
        Map<String, Object> started;
        try (RunningWebSocket socket = connectSessionRunningWebSocket(user.accessToken())) {
            socket.send("RUNNING_START", Map.of("runningRoomId", runningRoomId));
            started = data(socket.await("RUNNING_STARTED"));
        }

        // then
        assertThat(((Number) started.get("runningRoomId")).longValue()).isEqualTo(runningRoomId);
        assertThat((String) started.get("startedAt")).matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}");
        assertThat(started.get("targetDistanceMeters")).isNull();
        assertThat(((Number) started.get("nextSequence")).longValue()).isZero();
        assertThat(started.get("comboPeers")).isEqualTo(List.of());
        assertThat((List<?>) started.get("players")).singleElement().satisfies(player -> {
            Map<?, ?> me = (Map<?, ?>) player;
            assertThat(me.get("userId")).isEqualTo(user.userId());
            assertThat(me.get("nickname")).isEqualTo(user.nickname());
            assertThat(me.get("status")).isEqualTo("RUNNING");
        });
        assertThat(queryRunningDb("""
                SELECT r.status, p.status FROM running_rooms r
                JOIN running_players p ON p.running_room_id = r.running_room_id
                WHERE r.running_room_id = %d
                """.formatted(runningRoomId))).containsExactly("STARTED|RUNNING");
    }

    @Test
    @DisplayName("다시 붙어 RUNNING_START를 또 보내도 같은 ack를 받고 상태는 그대로다")
    void restartIsIdempotent() {
        // given
        TestUser user = signUpAndOnboard();
        long runningRoomId = openSoloRoomOnSession(user);
        try (RunningWebSocket first = connectSessionRunningWebSocket(user.accessToken())) {
            first.send("RUNNING_START", Map.of("runningRoomId", runningRoomId));
            first.await("RUNNING_STARTED");
        }

        // when
        Map<String, Object> again;
        try (RunningWebSocket second = connectSessionRunningWebSocket(user.accessToken())) {
            second.send("RUNNING_START", Map.of("runningRoomId", runningRoomId));
            again = data(second.await("RUNNING_STARTED"));
        }

        // then
        assertThat(((Number) again.get("runningRoomId")).longValue()).isEqualTo(runningRoomId);
        assertThat(queryRunningDb("""
                SELECT r.status, p.status FROM running_rooms r
                JOIN running_players p ON p.running_room_id = r.running_room_id
                WHERE r.running_room_id = %d
                """.formatted(runningRoomId))).containsExactly("STARTED|RUNNING");
    }

    @Test
    @DisplayName("방에 없는 사용자가 시작하면 NOT_ROOM_PLAYER이고 방은 그대로다")
    void outsiderIsNotRoomPlayer() {
        // given
        TestUser owner = signUpAndOnboard();
        TestUser outsider = signUpAndOnboard();
        long runningRoomId = openSoloRoomOnSession(owner);

        // when
        Map<String, Object> error;
        try (RunningWebSocket socket = connectSessionRunningWebSocket(outsider.accessToken())) {
            socket.send("RUNNING_START", Map.of("runningRoomId", runningRoomId));
            error = socket.awaitErrorPayload();
        }

        // then
        assertThat(error).containsEntry("code", "NOT_ROOM_PLAYER");
        assertThat(queryRunningDb("SELECT status FROM running_rooms WHERE running_room_id = %d"
                .formatted(runningRoomId))).containsExactly("MATCHED");
    }

    @Test
    @DisplayName("HEALTH_CHECK에 HEALTH_CHECKED로 답한다 — 시작 전 대기 연결을 이것으로 유지한다")
    void healthCheck() {
        // given
        TestUser user = signUpAndOnboard();

        // when & then
        try (RunningWebSocket socket = connectSessionRunningWebSocket(user.accessToken())) {
            socket.send("HEALTH_CHECK", Map.of());
            assertThat(data(socket.await("HEALTH_CHECKED"))).isEmpty();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Map<String, Object> envelope) {
        return (Map<String, Object>) envelope.get("data");
    }
}
