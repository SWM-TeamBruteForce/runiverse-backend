package com.runiverse.e2e.running;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.SseStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

// 혼자 달리기는 메인이 방을 열고(확정까지 한 번에) 세션이 뛰기를 맡는다 — 결과는 CDC로 메인에 돌아와 6-1 · 6-2 · 7-1이 읽는다.
// 세션 WS 자체의 시작 · 좌표 · 끝내기 규칙은 Session*E2eTest가 본다
@DisplayName("배포 이미지 대상 솔로 러닝 E2E 테스트")
class SoloRunningE2eTest extends E2eTestSupport {

    // 5m × 60구간 = 300m (finishSoloRunOnSession의 트랙)
    private static final int EXPECTED_DISTANCE_METERS = 300;
    private static final int DISTANCE_TOLERANCE_METERS = 50;
    private static final int SPLIT_DISTANCE_METERS = 10;   // running-finish.split-distance-meters
    // 앱은 APP_TIME_ZONE으로 돌고 recordedAt에는 오프셋이 없다 — 호스트 시간대로 만들면 어긋난다
    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 러닝 현황은 서버 주기(app-stream.home-activity-interval=30s)마다 온다 — 연결한 순간에 따라 거의 한 주기를 기다린다
    private static final Duration HOME_NOTICE_TIMEOUT = Duration.ofSeconds(45);

    // 한 테스트 안의 모든 좌표가 같은 기준시각을 써야 한다 — JUnit은 테스트마다 인스턴스를 새로 만든다
    private final LocalDateTime trackStartAt = LocalDateTime.now(APP_ZONE).minusSeconds(150);

    @Test
    @DisplayName("방 개설부터 세션에서 끝낸 결과·기록 목록 조회까지 실제 컨테이너 위에서 한 흐름으로 이어진다")
    void fullFlow() {
        // given - 1. 온보딩을 마친 사용자가 솔로 방을 연다. 시작 여부는 시각으로 본다(D-136) — 만든 순간이 시작 시각이다
        TestUser user = signUpAndOnboard();
        long runningRoomId = openSoloRoomOnSession(user);
        Response ready = get("/users/me/status", user.accessToken());
        assertThat(ready.status()).isEqualTo(200);
        assertThat(ready.text("status")).isEqualTo("RUNNING");
        assertThat(ready.text("type")).isEqualTo("SOLO");
        assertThat(ready.number("runningRoomId")).isEqualTo((int) runningRoomId);
        assertThat(ready.number("targetDistanceMeters")).isNull();

        // when - 2. 세션 WS로 시작하고 좌표를 흘려보낸 뒤 끝낸다. 결과가 메인에 반영될 때까지 기다린다
        runSoloOnSession(user, runningRoomId, trackStartAt);
        assertThat(get("/users/me/status", user.accessToken()).text("status")).isEqualTo("IDLE");

        // then - 3. 결과 요약이 본인 기록으로 채워진다
        Response results = get("/running-rooms/" + runningRoomId + "/results", user.accessToken());
        assertThat(results.status()).isEqualTo(200);
        assertThat(results.number("runningRoomId")).isEqualTo((int) runningRoomId);
        assertThat(results.text("startedAt")).isNotBlank();
        assertThat(results.text("finishedAt")).isNotBlank();
        // 경로는 폴리라인으로 저장됐다가 [위도, 경도] 배열로 풀려 나온다
        assertThat(results.list("routes")).isNotEmpty();

        List<Map<String, Object>> players = results.objects("players");
        assertThat(players).hasSize(1);
        Map<String, Object> me = players.get(0);
        assertThat(me.get("userId")).isEqualTo(user.userId());
        assertThat(me.get("isMe")).isEqualTo(true);
        assertThat(me.get("isDeleted")).isEqualTo(false);
        // 솔로 방은 목표 거리가 없어 사용자가 끝낸 것이 곧 완주다
        assertThat(me.get("status")).isEqualTo("COMPLETED");
        assertThat((Integer) me.get("totalDistanceMeters"))
                .isCloseTo(EXPECTED_DISTANCE_METERS, within(DISTANCE_TOLERANCE_METERS));
        assertThat((Integer) me.get("totalDurationSeconds")).isGreaterThanOrEqualTo(60);
        assertThat((Integer) me.get("totalCaloriesKcal")).isPositive();
        // 모든 좌표가 같은 케이던스라 가중 평균도 같은 값이어야 한다
        assertThat(me.get("averageCadenceSpm")).isEqualTo(SOLO_CADENCE_SPM);

        // 4. 같은 러닝이 구간별로도 쪼개져 나온다
        Response splits = get(
                "/running-rooms/" + runningRoomId + "/split-results", user.accessToken());
        assertThat(splits.status()).isEqualTo(200);
        assertThat(splits.number("splitDistanceMeters")).isEqualTo(SPLIT_DISTANCE_METERS);
        assertThat(splits.number("totalDistanceMeters"))
                .isCloseTo(EXPECTED_DISTANCE_METERS, within(DISTANCE_TOLERANCE_METERS));
        assertThat(splits.objects("players")).hasSize(1);

        List<Map<String, Object>> splitList = splits.objects("splits");
        assertThat(splitList).isNotEmpty();
        Map<String, Object> firstSplit = splitList.get(0);
        // 구간 번호는 1부터고 경계는 splitDistanceMeters의 배수다
        assertThat(firstSplit.get("splitNumber")).isEqualTo(1);
        assertThat(firstSplit.get("startDistanceMeters")).isEqualTo(0);
        assertThat(firstSplit.get("endDistanceMeters")).isEqualTo(SPLIT_DISTANCE_METERS);
        assertThat((List<?>) firstSplit.get("routes")).isNotEmpty();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> splitPlayers =
                (List<Map<String, Object>>) firstSplit.get("players");
        assertThat(splitPlayers).hasSize(1);
        assertThat(splitPlayers.get(0).get("userId")).isEqualTo(user.userId());
        assertThat((Integer) splitPlayers.get(0).get("durationSeconds")).isPositive();

        // 5. 기록 목록에도 같은 러닝이 한 건 나온다 — 출발 인원은 결과 화면의 참가자 수와 같다
        String day = trackStartAt.toLocalDate().toString();
        Response records = get("/users/me/running-records?from=" + day + "&to=" + day, user.accessToken());
        assertThat(records.status()).isEqualTo(200);
        List<Map<String, Object>> runningRecords = records.objects("runningRecords");
        assertThat(runningRecords).hasSize(1);
        Map<String, Object> record = runningRecords.get(0);
        assertThat(((Number) record.get("runningRoomId")).intValue()).isEqualTo((int) runningRoomId);
        assertThat(record.get("type")).isEqualTo("SOLO");
        assertThat(((Number) record.get("playerCount")).intValue()).isEqualTo(players.size());
        assertThat(record.get("startedAt")).isEqualTo(results.text("startedAt"));
        assertThat(record.get("totalDistanceMeters")).isEqualTo(me.get("totalDistanceMeters"));
        assertThat(record.get("totalDurationSeconds")).isEqualTo(me.get("totalDurationSeconds"));
        // 목록은 경로를 싣지 않는다 — 경로는 6-1·6-2에서만 본다
        assertThat(record).doesNotContainKey("routePolyline");
    }

    @Test
    @DisplayName("러닝을 끝내면 다시 솔로 방을 열 수 있다")
    void soloRoomIsReopenedAfterFinish() {
        // given
        TestUser user = signUpAndOnboard();
        long runningRoomId = finishSoloRunOnSession(user, trackStartAt);
        // when - 결과가 반영된 참가자는 더 이상 활성이 아니다
        Response reopened = post("/running-rooms/solo", Map.of(), user.accessToken());
        // then
        assertThat(reopened.status()).isEqualTo(201);
        assertThat(reopened.number("runningRoomId")).isNotEqualTo((int) runningRoomId);
    }

    @Test
    @DisplayName("솔로를 끝내면 홈 러닝 현황의 오늘 완주 소식에 가린 닉네임과 실제 거리로 실린다")
    void finishedSoloShowsUpInHomeActivity() {
        // given -> 목표 없는 솔로는 끝낸 것이 곧 완주다. 메인 사본에 반영된 뒤에 본다
        TestUser user = signUpAndOnboard();
        finishSoloRunOnSession(user, trackStartAt);
        String day = trackStartAt.toLocalDate().toString();
        Map<String, Object> record = get("/users/me/running-records?from=" + day + "&to=" + day, user.accessToken())
                .objects("runningRecords").get(0);

        // when -> 종료가 커밋된 뒤에 붙었으므로 받는 값은 이 완주까지 반영해 계산한 것이다
        Map<String, Object> activity;
        try (SseStream appStream = openAppStream(user.accessToken())) {
            activity = appStream.await("HOME_ACTIVITY", HOME_NOTICE_TIMEOUT);
        }

        // then
        assertThat(activity).containsOnlyKeys(
                "runningNowCount", "todayFinishedRuns", "todayFinishedCount", "yesterdayFinishedCount");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> runs = (List<Map<String, Object>>) activity.get("todayFinishedRuns");
        assertThat(runs).hasSizeLessThanOrEqualTo(3);
        Map<String, Object> mine = runs.stream()
                .filter(run -> ((Number) run.get("runningRecordId")).longValue()
                        == ((Number) record.get("runningRecordId")).longValue())
                .findFirst()
                .orElseThrow();
        assertThat(mine.get("nickname")).isEqualTo(user.nickname().substring(0, 1) + "**");
        assertThat(mine.get("distanceMeters")).isEqualTo(record.get("totalDistanceMeters"));
        assertThat(((Number) activity.get("todayFinishedCount")).intValue()).isPositive();
    }

    @Test
    @DisplayName("솔로 방을 열면 홈 러닝 현황의 지금 달리는 사람에 들어간다")
    void openSoloCountsAsRunningNow() {
        // given -> 시작은 세션만 알아 메인 참가자는 결과가 올 때까지 JOINED다. 만든 순간이 시작 시각이다(D-136)
        TestUser user = signUpAndOnboard();
        openSoloRoomOnSession(user);

        // when -> 방을 연 뒤에 붙었으므로 받는 값은 이 방까지 반영해 계산한 것이다
        Map<String, Object> activity;
        try (SseStream appStream = openAppStream(user.accessToken())) {
            activity = appStream.await("HOME_ACTIVITY", HOME_NOTICE_TIMEOUT);
        }

        // then -> 다른 테스트가 연 방도 함께 세므로 정확한 수는 보지 않는다
        assertThat(((Number) activity.get("runningNowCount")).intValue()).isPositive();
    }

    @Test
    @DisplayName("이미 진행 중인 러닝이 있으면 솔로 방을 새로 열 수 없다")
    void soloRoomIsOpenedOnlyOnce() {
        // given
        TestUser user = signUpAndOnboard();
        assertThat(post("/running-rooms/solo", Map.of(), user.accessToken()).status())
                .isEqualTo(201);
        // when
        Response second = post("/running-rooms/solo", Map.of(), user.accessToken());
        // then
        assertThat(second.status()).isEqualTo(409);
        assertThat(second.text("code")).isEqualTo("RUNNING_ALREADY_IN_PROGRESS");
    }

    @Test
    @DisplayName("온보딩을 마치지 않으면 솔로 러닝을 시작할 수 없다")
    void onboardingIsRequired() {
        // given - 가입만 하고 온보딩은 건너뛴다. 평균 페이스가 없으면 방을 열 수 없다
        String accessToken = signUp(uniqueEmail(), "Password123!");
        // when
        Response response = post("/running-rooms/solo", Map.of(), accessToken);
        // then
        assertThat(response.status()).isEqualTo(409);
        assertThat(response.text("code")).isEqualTo("ONBOARDING_NOT_COMPLETED");
    }

    @Test
    @DisplayName("남의 방 결과는 403, 없는 방은 404로 갈린다")
    void resultsAreGuarded() {
        // given
        TestUser owner = signUpAndOnboard();
        TestUser stranger = signUpAndOnboard();
        long runningRoomId = openSoloRoomOnSession(owner);
        // when
        Response forbidden =
                get("/running-rooms/" + runningRoomId + "/results", stranger.accessToken());
        Response notFound = get("/running-rooms/99999999/results", stranger.accessToken());
        // then - 순서가 뒤집히면 없는 방에 403이 나가면서 방의 존재 여부가 새어 나간다
        assertThat(forbidden.status()).isEqualTo(403);
        assertThat(forbidden.text("code")).isEqualTo("NOT_ROOM_PLAYER");
        assertThat(notFound.status()).isEqualTo(404);
        assertThat(notFound.text("code")).isEqualTo("NOT_FOUND");
    }
}
