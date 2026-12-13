package com.runiverse.e2e.multiinstance;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.SseStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// ALB 뒤 다중 인스턴스를 흉내 낸다 — 같은 DB·Redis에 붙은 앱 두 대에 테스트가 직접 골라 붙는다.
// 기본 E2E 스택은 앱 한 대라 두 번째 인스턴스(E2E_SECOND_BASE_URL)를 띄운 경우에만 돈다.
// 기대값은 "올바른 동작"이다 — 실패하면 그 경우가 아직 다중 인스턴스에서 지켜지지 않는다는 뜻이다
// (architecture.md 「다중 인스턴스」의 세 경우)
@EnabledIfEnvironmentVariable(named = "E2E_SECOND_BASE_URL", matches = ".+")
@DisplayName("다중 인스턴스(로드 밸런서) E2E 테스트")
class MultiInstanceE2eTest extends E2eTestSupport {

    private static final LocalDate TOMORROW = RUN_DATE.plusDays(1);
    // 오지 않아야 할 이벤트를 기다리는 시간 — Redis 왕복은 수십 ms라 넉넉하다
    private static final Duration QUIET = Duration.ofSeconds(3);

    private static String one() {
        return primaryBaseUrl();
    }

    private static String two() {
        return secondBaseUrl();
    }

    private Response apply(String baseUrl, TestUser user, LocalDateTime slot, int distance) {
        Response response = postOn(baseUrl, "/match-rooms", Map.of(
                "scheduledStartAt", slot.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                "targetDistanceMeters", distance), user.accessToken());
        assertThat(response.status()).as("매칭 신청 %s", response.body()).isEqualTo(201);
        return response;
    }

    private void leave(String baseUrl, TestUser user) {
        postOn(baseUrl, "/match-rooms/leave", null, user.accessToken());
    }

    private Response chat(String baseUrl, TestUser user, int roomId, String content) {
        Response response = postOn(baseUrl, "/match-rooms/" + roomId + "/chats", Map.of("content", content),
                user.accessToken());
        assertThat(response.status()).as("채팅 보내기 %s", response.body()).isEqualTo(201);
        return response;
    }

    private static int roomOf(Map<String, Object> event) {
        Object data = event.get("data");
        if (data instanceof Map<?, ?> map && map.get("runningRoomId") instanceof Number number) {
            return number.intValue();
        }
        return -1;
    }

    private static List<String> namesOf(List<Map<String, Object>> events) {
        return events.stream().map(event -> (String) event.get("event")).toList();
    }

    @Nested
    @DisplayName("매칭 스트림")
    class MatchStreamTest {

        @Test
        @DisplayName("[같은 인스턴스] 옛 연결을 연 채 새 방으로 갈아타면 옛 방 채팅·인원 변동이 새 연결로 가지 않는다")
        void sameInstanceRoomSwitchDoesNotLeak() {
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            TestUser minji = signUpAndOnboard();
            int oldRoom = apply(one(), chulsu, TOMORROW.atTime(18, 0), 3000).number("runningRoomId");
            apply(one(), younghee, TOMORROW.atTime(18, 0), 3000);
            apply(one(), minji, TOMORROW.atTime(18, 0), 3000);

            try (SseStream oldStream = openMatchStreamOn(one(), chulsu.accessToken());
                 SseStream minjiStream = openMatchStreamOn(one(), minji.accessToken())) {
                oldStream.await("MATCH_ROOM_ENTRANCE");
                minjiStream.await("MATCH_ROOM_ENTRANCE");

                // 철수가 나가기 뒤 앱이 옛 스트림을 닫기 전에 새 방 스트림을 같은 인스턴스에 연다
                leave(one(), chulsu);
                int newRoom = apply(one(), chulsu, TOMORROW.atTime(19, 0), 3000).number("runningRoomId");
                try (SseStream newStream = openMatchStreamOn(one(), chulsu.accessToken())) {
                    assertThat(newStream.await("MATCH_ROOM_ENTRANCE").get("runningRoomId")).isEqualTo(newRoom);
                    // 같은 인스턴스라 서버가 옛 스트림을 바로 닫는다
                    assertThat(namesOf(oldStream.drainFor(QUIET))).contains(SseStream.ENDED);

                    // 옛 방에서 영희가 말하고(다른 인스턴스로 보냄), 민지가 나가 인원이 바뀐다
                    chat(two(), younghee, oldRoom, "옛 방에서 보낸 말");
                    assertThat(minjiStream.await("ROOM_CHAT_SENT").get("runningRoomId")).isEqualTo(oldRoom);
                    leave(one(), minji);

                    // then - 새 연결로는 옛 방 이벤트가 하나도 오면 안 된다
                    List<Map<String, Object>> leaked = newStream.drainFor(QUIET).stream()
                            .filter(event -> roomOf(event) == oldRoom).toList();
                    assertThat(namesOf(leaked)).as("새 연결로 새어 들어온 옛 방 이벤트").isEmpty();
                }
            } finally {
                leave(one(), chulsu);
                leave(one(), younghee);
            }
        }

        @Test
        @DisplayName("[다른 인스턴스] 다른 인스턴스에서 새 방으로 갈아타면 새 연결은 깨끗하고, 옛 인스턴스의 옛 연결은 닫힌다")
        void crossInstanceRoomSwitch() {
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            int oldRoom = apply(one(), chulsu, TOMORROW.atTime(20, 0), 5000).number("runningRoomId");
            apply(one(), younghee, TOMORROW.atTime(20, 0), 5000);

            try (SseStream oldStream = openMatchStreamOn(one(), chulsu.accessToken())) {
                oldStream.await("MATCH_ROOM_ENTRANCE");

                // 철수가 나가기·재신청·새 스트림을 모두 다른 인스턴스로 한다(로드 밸런서가 그렇게 보낸 경우)
                leave(two(), chulsu);
                int newRoom = apply(two(), chulsu, TOMORROW.atTime(21, 0), 5000).number("runningRoomId");
                try (SseStream newStream = openMatchStreamOn(two(), chulsu.accessToken())) {
                    assertThat(newStream.await("MATCH_ROOM_ENTRANCE").get("runningRoomId")).isEqualTo(newRoom);
                    chat(two(), younghee, oldRoom, "옛 방에서 보낸 말");

                    // then - 새 인스턴스는 옛 방을 구독하지 않아 새 연결은 깨끗하다
                    assertThat(newStream.drainFor(QUIET).stream().filter(event -> roomOf(event) == oldRoom).toList())
                            .as("새 연결로 새어 들어온 옛 방 이벤트").isEmpty();
                    // then - 옛 인스턴스의 옛 연결은 대체됐으니 닫혀야 하고, 옛 방 채팅을 계속 받으면 안 된다
                    List<Map<String, Object>> oldEvents = oldStream.drainFor(QUIET);
                    assertThat(namesOf(oldEvents)).as("옛 인스턴스의 옛 연결이 받은 것").doesNotContain("ROOM_CHAT_SENT");
                    assertThat(namesOf(oldEvents)).as("옛 인스턴스가 옛 연결을 닫았는가").contains(SseStream.ENDED);
                }
            } finally {
                leave(one(), chulsu);
                leave(one(), younghee);
            }
        }

        @Test
        @DisplayName("[다른 인스턴스] 같은 방으로 다른 인스턴스에 다시 붙으면 옛 연결이 닫혀 이벤트가 두 번 오지 않는다")
        void crossInstanceSameRoomReconnect() {
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            int room = apply(one(), chulsu, TOMORROW.atTime(22, 0), 5000).number("runningRoomId");
            apply(one(), younghee, TOMORROW.atTime(22, 0), 5000);

            try (SseStream oldStream = openMatchStreamOn(one(), chulsu.accessToken())) {
                oldStream.await("MATCH_ROOM_ENTRANCE");
                // 앱 재시작처럼 같은 방으로 새 연결이 붙는데, 이번에는 다른 인스턴스다
                try (SseStream newStream = openMatchStreamOn(two(), chulsu.accessToken())) {
                    newStream.await("MATCH_ROOM_ENTRANCE");
                    chat(one(), younghee, room, "같은 방 메시지");

                    // then - 새 연결은 받는다
                    assertThat(newStream.await("ROOM_CHAT_SENT").get("runningRoomId")).isEqualTo(room);
                    // then - 옛 연결은 닫혀야 하고 같은 메시지를 또 받으면 안 된다
                    List<Map<String, Object>> oldEvents = oldStream.drainFor(QUIET);
                    assertThat(namesOf(oldEvents)).as("옛 연결이 받은 것").doesNotContain("ROOM_CHAT_SENT");
                    assertThat(namesOf(oldEvents)).as("옛 인스턴스가 옛 연결을 닫았는가").contains(SseStream.ENDED);
                }
            } finally {
                leave(one(), chulsu);
                leave(one(), younghee);
            }
        }

        @Test
        @DisplayName("[다른 인스턴스] 채팅은 인스턴스를 넘어 상대에게 가고 보낸 사람에게는 가지 않는다")
        void chatCrossesInstances() {
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            int room = apply(one(), chulsu, TOMORROW.atTime(18, 0), 10000).number("runningRoomId");
            apply(two(), younghee, TOMORROW.atTime(18, 0), 10000);

            try (SseStream chulsuStream = openMatchStreamOn(one(), chulsu.accessToken());
                 SseStream youngheeStream = openMatchStreamOn(two(), younghee.accessToken())) {
                chulsuStream.await("MATCH_ROOM_ENTRANCE");
                youngheeStream.await("MATCH_ROOM_ENTRANCE");

                // when - 영희가 인스턴스 2로, 철수가 인스턴스 1로 보낸다
                Response fromYounghee = chat(two(), younghee, room, "2번에서 보냄");
                Response fromChulsu = chat(one(), chulsu, room, "1번에서 보냄");

                // then - 각자 상대 것만 받는다(자기 것이 먼저 왔다면 첫 이벤트가 자기 chatId다)
                assertThat(chulsuStream.await("ROOM_CHAT_SENT")).isEqualTo(fromYounghee.body());
                assertThat(youngheeStream.await("ROOM_CHAT_SENT")).isEqualTo(fromChulsu.body());
            } finally {
                leave(one(), chulsu);
                leave(one(), younghee);
            }
        }

        @Test
        @DisplayName("[다른 인스턴스] 다른 인스턴스로 들어온 참가자가 이 인스턴스 스트림의 인원 변동으로 보인다")
        void roomUpdateCrossesInstances() {
            TestUser chulsu = signUpAndOnboard();
            TestUser younghee = signUpAndOnboard();
            apply(one(), chulsu, TOMORROW.atTime(19, 0), 10000);

            try (SseStream chulsuStream = openMatchStreamOn(one(), chulsu.accessToken())) {
                chulsuStream.await("MATCH_ROOM_ENTRANCE");

                // when - 영희가 인스턴스 2로 같은 슬롯에 신청한다
                apply(two(), younghee, TOMORROW.atTime(19, 0), 10000);

                // then
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> players =
                        (List<Map<String, Object>>) chulsuStream.await("MATCH_ROOM_UPDATED").get("players");
                assertThat(players).extracting(player -> player.get("userId"))
                        .containsExactlyInAnyOrder(chulsu.userId(), younghee.userId());
            } finally {
                leave(one(), chulsu);
                leave(one(), younghee);
            }
        }
    }

    @Nested
    @DisplayName("분리 전 선행 수정(M0) — 두 인스턴스에서")
    class PreSplitFixesTest {

        @Test
        @DisplayName("[F6] 두 인스턴스 모두 liveness · readiness가 토큰 없이 UP이다")
        void probesUpOnBothInstances() {
            for (String baseUrl : List.of(one(), two())) {
                assertThat(getOn(baseUrl, "/actuator/health/liveness", null).text("status")).isEqualTo("UP");
                assertThat(getOn(baseUrl, "/actuator/health/readiness", null).text("status")).isEqualTo("UP");
            }
        }

        @Test
        @DisplayName("[F9] 다른 인스턴스를 정지 신호로 내렸다 올리면 graceful로 내려가고 다시 UP이다")
        void restartedInstanceShutsDownGracefully() {
            // when - 인스턴스 2를 SIGTERM으로 내렸다 올린다(배포와 같은 길)
            restartSecondInstance(Duration.ofSeconds(120));

            // then
            assertThat(secondContainerLogs()).contains("Graceful shutdown complete");
            assertThat(getOn(two(), "/actuator/health/readiness", null).text("status")).isEqualTo("UP");
        }
    }
}
