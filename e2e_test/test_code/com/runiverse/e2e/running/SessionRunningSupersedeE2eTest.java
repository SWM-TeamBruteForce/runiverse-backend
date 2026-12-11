package com.runiverse.e2e.running;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.RunningWebSocket;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 세션 러닝 WS의 연결 갈아타기(M3 3-2, D-118) — 같은 사람이 다시 붙으면 옛 연결만 4001로 닫히고 새 연결은 남는다.
// 다른 인스턴스는 세션 Redis 방 채널(running-session:room:*)로 알린다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 세션 러닝 연결 갈아타기 E2E 테스트")
class SessionRunningSupersedeE2eTest extends E2eTestSupport {

    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(10);
    // 늦게 온 통지가 새 연결을 닫지 않는지 지켜보는 시간
    private static final Duration QUIET_WINDOW = Duration.ofSeconds(2);
    private static final int SUPERSEDED = 4001;

    @Test
    @DisplayName("[같은 인스턴스] 같은 사람이 다시 붙어 시작하면 옛 연결이 4001로 닫히고 새 연결은 살아 있다")
    void sameInstanceReconnectClosesOld() {
        // given
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);

        try (RunningWebSocket oldSocket = connectSessionRunningWebSocket(runner.accessToken())) {
            start(oldSocket, room);
            try (RunningWebSocket newSocket = connectSessionRunningWebSocket(runner.accessToken())) {
                // when
                start(newSocket, room);

                // then
                assertThat(oldSocket.awaitClosed(CLOSE_TIMEOUT)).isEqualTo(SUPERSEDED);
                assertAlive(newSocket);
            }
        }
    }

    @Test
    @DisplayName("[같은 인스턴스] 같은 소켓이 RUNNING_START를 다시 보내도 자기를 닫지 않는다")
    void resendDoesNotCloseItself() {
        // given
        TestUser runner = signUpAndOnboard();
        long room = openSoloRoomOnSession(runner);

        try (RunningWebSocket socket = connectSessionRunningWebSocket(runner.accessToken())) {
            // when
            start(socket, room);
            start(socket, room);

            // then - 자기 통지를 되받아도 같은 연결이라 닫지 않는다
            assertAlive(socket);
        }
    }

    @Nested
    @EnabledIfEnvironmentVariable(named = "E2E_SECOND_SESSION_DIRECT_URL", matches = ".+")
    @DisplayName("다른 세션 인스턴스")
    class CrossInstance {

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션으로 다시 붙으면 방 채널 통지로 옛 세션의 연결이 4001로 닫힌다")
        void crossInstanceReconnectClosesOld() {
            // given
            TestUser runner = signUpAndOnboard();
            long room = openSoloRoomOnSession(runner);

            try (RunningWebSocket oldSocket = connectOn(sessionDirectUrl(), runner)) {
                start(oldSocket, room);
                try (RunningWebSocket newSocket = connectOn(secondSessionDirectUrl(), runner)) {
                    // when
                    start(newSocket, room);

                    // then - 두 번째 세션이 알린 통지를 첫 세션이 받아 닫는다
                    assertThat(oldSocket.awaitClosed(CLOSE_TIMEOUT)).isEqualTo(SUPERSEDED);
                    assertAlive(newSocket);
                }
            }
        }

        @Test
        @DisplayName("[다른 인스턴스] 다른 세션에 갔다가 곧 돌아와도 돌아온 연결은 닫히지 않는다")
        void returningConnectionSurvives() {
            // given
            TestUser runner = signUpAndOnboard();
            long room = openSoloRoomOnSession(runner);

            try (RunningWebSocket first = connectOn(sessionDirectUrl(), runner)) {
                start(first, room);
                try (RunningWebSocket away = connectOn(secondSessionDirectUrl(), runner)) {
                    start(away, room);
                    assertThat(first.awaitClosed(CLOSE_TIMEOUT)).isEqualTo(SUPERSEDED);
                    try (RunningWebSocket back = connectOn(sessionDirectUrl(), runner)) {
                        // when
                        start(back, room);

                        // then - 다른 세션의 연결만 닫히고, 그보다 늦게 붙은 연결은 그 통지에 닫히지 않는다(D-118 3)
                        assertThat(away.awaitClosed(CLOSE_TIMEOUT)).isEqualTo(SUPERSEDED);
                        assertAlive(back);
                    }
                }
            }
        }

        private RunningWebSocket connectOn(String sessionBaseUrl, TestUser runner) {
            return connectSessionRunningWebSocketOn(sessionBaseUrl, runner.accessToken());
        }
    }

    private static void start(RunningWebSocket socket, long room) {
        socket.send("RUNNING_START", Map.of("runningRoomId", room));
        socket.await("RUNNING_STARTED");
    }

    // 지켜보는 동안 닫히지 않고, 그 뒤에도 답한다
    private static void assertAlive(RunningWebSocket socket) {
        assertThat(socket.drainFor(QUIET_WINDOW))
                .noneMatch(message -> RunningWebSocket.CLOSED_EVENT.equals(message.get("event")));
        socket.send("HEALTH_CHECK", Map.of());
        socket.await("HEALTH_CHECKED");
    }
}
