package com.runiverse.e2e.running;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;

// Kafka는 최소 한 번 전달한다 — 같은 이벤트가 다시 와도 세션 DB에는 한 번만 반영된다.
// 계약 픽스처를 브로커에 직접 넣어 실제 inbox SQL(ON CONFLICT)과 방 '없을 때만 넣기'를 본다
@SessionEngineOnly
@DisplayName("배포 이미지 대상 계약 메시지 중복 전달 E2E 테스트")
class ContractDuplicateDeliveryE2eTest extends E2eTestSupport {

    private static final String SOLO_FIXTURE = "running-room.confirmed/solo";
    private static final String ROOM_CONFIRMED_TOPIC = contractTopic(SOLO_FIXTURE);

    @Test
    @DisplayName("같은 방 확정을 같은 id로 두 번 받으면 inbox · 방 · 참가가 한 줄씩이다")
    void duplicateRoomConfirmedIsAppliedOnce() {
        // given - 메인이 매기는 번호와 겹치지 않게 큰 번호를 쓰고, 실행마다 새 값으로 바꾼다
        long runningRoomId = ThreadLocalRandom.current().nextLong(9_000_000_000L, 9_900_000_000L);
        String key = Long.toString(runningRoomId);
        UUID userId = uuidV7();
        ObjectNode body = soloRoom(runningRoomId, userId, "첫닉네임");
        String eventId = uuidV7().toString();

        produceToKafka(ROOM_CONFIRMED_TOPIC, key, eventId, body);
        assertThat(awaitRunningDb(inboxCount(eventId), rows -> rows.equals(List.of("1"))))
                .as("첫 전달이 반영되지 않았다 — 픽스처가 세션에서 거절돼 보관됐는지 본다")
                .containsExactly("1");

        // when - 같은 이벤트를 다시 보낸다. 이어서 같은 방(같은 key → 같은 파티션)에 새 id로 다른 값을 보낸다
        produceToKafka(ROOM_CONFIRMED_TOPIC, key, eventId, body);
        String laterEventId = uuidV7().toString();
        produceToKafka(ROOM_CONFIRMED_TOPIC, key, laterEventId, soloRoom(runningRoomId, userId, "나중닉네임"));

        // then - 파티션 안은 순서대로 처리한다 — 나중 이벤트가 inbox에 있으면 그 앞의 중복도 처리가 끝났다
        assertThat(awaitRunningDb(inboxCount(laterEventId), rows -> rows.equals(List.of("1"))))
                .containsExactly("1");
        assertThat(queryRunningDb(inboxCount(eventId))).containsExactly("1");
        // 중복이 inbox에서 걸러졌다 — 키 충돌 예외로 보관 표에 넘어간 것이 아니다(행 수만으로는 둘을 못 가른다)
        assertThat(queryRunningDb("""
                SELECT count(*) FROM inbox_archived_events WHERE topic = '%s' AND message_key = '%s'
                """.formatted(ROOM_CONFIRMED_TOPIC, key))).containsExactly("0");

        // 방이 이미 있으면 아무것도 바꾸지 않는다 — 처음 넣은 값이 남는다
        assertThat(queryRunningDb(
                "SELECT count(*) FROM running_rooms WHERE running_room_id = " + runningRoomId))
                .containsExactly("1");
        assertThat(queryRunningDb(
                "SELECT nickname FROM running_players WHERE running_room_id = " + runningRoomId))
                .containsExactly("첫닉네임");
    }

    // 계약 픽스처의 혼자 달리기 확정 — 혼자 달리기는 시작 · 강제 종료 예약을 걸지 않아 다른 테스트에 닿지 않는다
    private static ObjectNode soloRoom(long runningRoomId, UUID userId, String nickname) {
        ObjectNode body = contractValue(SOLO_FIXTURE);
        body.put("running_room_id", runningRoomId);
        body.put("start_at", OffsetDateTime.now(ZoneOffset.ofHours(9)).plusHours(1)
                .truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        ObjectNode player = (ObjectNode) body.get("players").get(0);
        player.put("running_player_id", runningRoomId);
        player.put("user_id", userId.toString());
        ((ObjectNode) player.get("profile")).put("nickname", nickname);
        return body;
    }

    // 세션은 사용자 ID가 UUIDv7이어야 받는다 — 이벤트 id도 보내는 쪽 아웃박스처럼 v7로 만든다
    private static UUID uuidV7() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        long msb = (System.currentTimeMillis() << 16) | 0x7000L | (random.nextLong() & 0x0FFFL);
        long lsb = (random.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
    }

    private static String inboxCount(String eventId) {
        return "SELECT count(*) FROM inbox_events WHERE topic = '%s' AND event_id = '%s'"
                .formatted(ROOM_CONFIRMED_TOPIC, eventId);
    }
}
