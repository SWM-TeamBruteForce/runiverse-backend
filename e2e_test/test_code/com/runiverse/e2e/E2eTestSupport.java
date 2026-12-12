package com.runiverse.e2e;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.DoubleSupplier;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 배포될 도커 이미지를 그대로 띄운 뒤 컨테이너 밖에서 HTTP로만 검증하는 E2E의 공통 뼈대.
 * 프로덕션 모듈과 분리된 프로젝트라 앱 클래스를 참조할 수 없고, 그래서 블랙박스가 강제된다.
 */
public abstract class E2eTestSupport {

    // 슬롯 날짜의 기준일 — 한 번 실행에 하나다. 클래스마다 오늘을 따로 구하면 실행이 KST 자정을 넘을 때
    // 자정 앞 클래스의 N+1일과 자정 뒤 클래스의 N일이 같은 날이 되어, 같은 시각 · 거리의 남의 방에 섞인다
    protected static final LocalDate RUN_DATE = LocalDate.now(ZoneId.of("Asia/Seoul"));
    // run-e2e.sh가 export한 값을 그대로 받는다
    private static final String BASE_URL =
            System.getenv().getOrDefault("E2E_BASE_URL", "http://localhost:8080/api/v1");
    private static final String APP_CONTAINER =
            System.getenv().getOrDefault("E2E_APP_CONTAINER", "runiverse-e2e-app");
    // compose가 container_name 없이 붙이는 기본 이름이다 — compose.yml의 프로젝트명·서비스명과 같아야 한다
    private static final String S3_CONTAINER =
            System.getenv().getOrDefault("E2E_S3_CONTAINER", "runiverse-e2e-localstack-1");
    private static final String POSTGRES_CONTAINER =
            System.getenv().getOrDefault("E2E_POSTGRES_CONTAINER", "runiverse-e2e-postgres-1");
    private static final String RUNNING_DB_CONTAINER =
            System.getenv().getOrDefault("E2E_RUNNING_DB_CONTAINER", "runiverse-e2e-running-db-1");
    private static final String KAFKA_CONTAINER =
            System.getenv().getOrDefault("E2E_KAFKA_CONTAINER", "runiverse-e2e-kafka-1");
    // 서비스 사이 Kafka 계약 픽스처 — 메인 · 세션 테스트와 같은 파일이다. Gradle은 e2e_test에서 돈다
    private static final Path CONTRACTS_DIR =
            Path.of(System.getenv().getOrDefault("E2E_CONTRACTS_DIR", "../contracts"));
    private static final String REDIS_CONTAINER =
            System.getenv().getOrDefault("E2E_REDIS_CONTAINER", "runiverse-e2e-redis-1");
    // 지표는 경로 프록시를 거치지 않고 앱 포트로 직접 긁는다 — 두 번째 인스턴스는 E2E_SECOND_BASE_URL을 쓴다
    private static final String APP_DIRECT_URL =
            System.getenv().getOrDefault("E2E_APP_DIRECT_URL", "http://localhost:8080/api/v1");
    private static final String SESSION_DIRECT_URL =
            System.getenv().getOrDefault("E2E_SESSION_DIRECT_URL", "http://localhost:8090/api/v1");
    private static final String PROMETHEUS_PATH = "/actuator/prometheus";
    // 대조 창의 수(D-131) — 메인 · 세션이 같은 이름으로 내고 kind=records|segments|splits|combos로 갈린다
    protected static final String RECONCILE_COUNT = "runiverse_running_reconcile_count";
    // 대조 창(reconcile.window) — 진단 쿼리가 게이지와 같은 창을 본다
    private static final String RECONCILE_WINDOW = "(now() AT TIME ZONE 'Asia/Seoul') - interval '6 hours'";
    // 매칭 방 확정 계약 픽스처 — 두 사람 방을 세션에 넣을 때 쓴다(openPairRoomOnSession)
    private static final String MATCH_CONFIRMED_FIXTURE = "running-room.confirmed/match";
    // 두 번째 인스턴스 — compose.yml의 app2 container_name과 같아야 한다
    private static final String SECOND_APP_CONTAINER =
            System.getenv().getOrDefault("E2E_SECOND_APP_CONTAINER", "runiverse-e2e-app2");
    // 혼자 달리기 한 번(finishSoloRunOnSession)의 트랙 — 점 수 · 배치 · 케이던스, 끝내기 응답 대기
    protected static final int SOLO_POINT_COUNT = 61;
    protected static final int SOLO_CADENCE_SPM = 170;
    private static final int SOLO_BATCH_SIZE = 10;
    private static final Duration SOLO_FINISH_TIMEOUT = Duration.ofSeconds(20);
    private static final String MAIL_LOG_MARKER = "[인증] 인증 메일 발송 건너뜀: 로컬 프로필";
    private static final Pattern VERIFICATION_CODE = Pattern.compile("\\d{6}");
    private static final int CODE_LOOKUP_RETRIES = 10;
    private static final int MAIL_BODY_LINES = 5;
    // 서버가 앱 버전 헤더가 없는 요청을 거절한다 — 따로 넘기지 않으면 지원하는 앱처럼 싣는다.
    // 값은 sql/app-versions.sql의 안드로이드 최신 버전이다
    private static final Map<String, String> SUPPORTED_APP_VERSION =
            Map.of("X-App-Platform", "ANDROID", "X-App-Version", "1.2.0");
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public record Response(int status, Map<String, Object> body) {

        public String text(String field) {
            return (String) body.get(field);
        }

        // JSON 숫자는 크기에 따라 Integer·Long·Double로 흩어져 온다 — 읽는 쪽에서 캐스팅하지 않게 모은다
        public Integer number(String field) {
            Object value = body.get(field);
            return value == null ? null : ((Number) value).intValue();
        }

        public Boolean bool(String field) {
            return (Boolean) body.get(field);
        }

        @SuppressWarnings("unchecked")
        public List<Map<String, Object>> objects(String field) {
            return (List<Map<String, Object>>) body.get(field);
        }

        // routes처럼 객체가 아니라 [위도, 경도] 배열이 담긴 목록은 원소 타입을 못 박지 않는다
        public List<?> list(String field) {
            return (List<?>) body.get(field);
        }
    }

    /** 가입·온보딩까지 마친 사용자. 러닝처럼 온보딩이 전제인 흐름은 전부 여기서 출발한다. */
    public record TestUser(String userId, String email, String password, String nickname,
                           String accessToken) {

    }

    protected Response post(String path, Map<String, ?> request) {
        return post(path, request, null);
    }

    // DB를 비울 수 없으므로 테스트마다 겹치지 않는 값을 쓴다
    protected String uniqueEmail() {
        return "runner-" + shortId() + "@runiverse.test";
    }

    // 닉네임은 2~16자에 한글·영문·숫자·_ 만 허용된다
    protected String uniqueNickname() {
        return "runner" + shortId();
    }

    private Response exchange(String method, String path, Map<String, ?> request,
                              String accessToken, Map<String, String> headers) {
        return exchange(BASE_URL, method, path, request, accessToken, headers);
    }

    private Response exchange(String baseUrl, String method, String path, Map<String, ?> request,
                              String accessToken, Map<String, String> headers) {
        // 본문 없는 메서드에 빈 문자열을 실으면 Content-Type만 남아 서버가 파싱을 시도한다
        HttpRequest.BodyPublisher body = request == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(toJson(request), StandardCharsets.UTF_8);
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(10))
                .method(method, body);
        if (request != null) {
            builder.header("Content-Type", "application/json");
        }
        if (accessToken != null) {
            builder.header("Authorization", "Bearer " + accessToken);
        }
        headers.forEach(builder::header);
        HttpResponse<String> response = send(builder.build());
        return new Response(response.statusCode(), parse(response.body()));
    }

    protected Response get(String path, String accessToken) {
        return exchange("GET", path, null, accessToken, SUPPORTED_APP_VERSION);
    }

    /** 기본 앱 버전 헤더 대신 이 헤더만 싣는다 — 빈 맵이면 앱 버전 헤더 없이 보낸다. */
    protected Response get(String path, String accessToken, Map<String, String> headers) {
        return exchange("GET", path, null, accessToken, headers);
    }

    protected Response post(String path, Map<String, ?> request, String accessToken) {
        return exchange("POST", path, request, accessToken, SUPPORTED_APP_VERSION);
    }

    /** 기본 앱 버전 헤더 대신 이 헤더만 싣는다 — 구버전 앱의 요청을 흉내 낼 때 쓴다. */
    protected Response post(String path, Map<String, ?> request, String accessToken, Map<String, String> headers) {
        return exchange("POST", path, request, accessToken, headers);
    }

    protected Response patch(String path, Map<String, ?> request, String accessToken) {
        return exchange("PATCH", path, request, accessToken, SUPPORTED_APP_VERSION);
    }

    /** 친구 요청 수락처럼 본문 없이 리소스를 갈아끼우는 PUT이다. */
    protected Response put(String path, String accessToken) {
        return exchange("PUT", path, null, accessToken, SUPPORTED_APP_VERSION);
    }

    protected Response delete(String path, String accessToken) {
        return exchange("DELETE", path, null, accessToken, SUPPORTED_APP_VERSION);
    }

    /** 기본 앱 버전 헤더 대신 이 헤더만 싣는다 — 구버전 앱의 요청을 흉내 낼 때 쓴다. */
    protected Response delete(String path, String accessToken, Map<String, String> headers) {
        return exchange("DELETE", path, null, accessToken, headers);
    }

    /**
     * 탈퇴(12-4)하고 계정이 실제로 지워질 때까지 기다린다. 204는 접수일 뿐이다 —
     * 세션이 정리 완료(14-6)를 보내고 메인이 받아 saga를 끝내야 계정이 지워진다(D-125)
     */
    protected void deleteAccountAndAwait(TestUser user) {
        Response deleted = delete("/users/me", user.accessToken());
        if (deleted.status() != 204) {
            throw new IllegalStateException("탈퇴 실패: status=" + deleted.status() + ", body=" + deleted.body());
        }
        awaitAccountDeleted(user);
    }

    /** 계정 행이 사라졌는지 본다 — 탈퇴 saga가 끝날 때까지 기다린다(끝까지 못 만나면 실패). */
    protected void awaitAccountDeleted(TestUser user) {
        List<String> state = awaitMainDb("SELECT state FROM saga_instances WHERE saga_type = 'ACCOUNT_DELETION' "
                + "AND target_id = '" + user.userId() + "'", rows -> rows.equals(List.of("COMPLETED")));
        if (!state.equals(List.of("COMPLETED"))) {
            throw new IllegalStateException("탈퇴 saga가 끝나지 않았습니다: " + state);
        }
        List<String> users = queryMainDb("SELECT count(*) FROM users WHERE user_id = '" + user.userId() + "'");
        if (!users.equals(List.of("0"))) {
            throw new IllegalStateException("saga는 끝났는데 계정이 남았습니다: " + users);
        }
    }

    // ---------- 다중 인스턴스 — 로드 밸런서 대신 테스트가 붙을 앱 인스턴스를 고른다 ----------
    // 기본 스택은 앱 한 대다. 두 번째 인스턴스(E2E_SECOND_BASE_URL)를 띄운 경우에만 쓴다(MultiInstanceE2eTest)

    // 첫 메인 인스턴스에 바로 붙는다 — 프록시를 거치지 않고 두 인스턴스를 골라 붙을 때 쓴다
    protected static String primaryBaseUrl() {
        return APP_DIRECT_URL;
    }

    protected static String secondBaseUrl() {
        return System.getenv("E2E_SECOND_BASE_URL");
    }

    protected Response getOn(String baseUrl, String path, String accessToken) {
        return exchange(baseUrl, "GET", path, null, accessToken, SUPPORTED_APP_VERSION);
    }

    protected Response postOn(String baseUrl, String path, Map<String, ?> request, String accessToken) {
        return exchange(baseUrl, "POST", path, request, accessToken, SUPPORTED_APP_VERSION);
    }

    protected SseStream openMatchStreamOn(String baseUrl, String accessToken) {
        return SseStream.open(HTTP_CLIENT, baseUrl + "/match-rooms/stream", accessToken, SUPPORTED_APP_VERSION);
    }

    /**
     * 세션의 러닝 WebSocket에 앱처럼 경로 프록시로 붙는다 — 프록시의 러닝 WS 규칙(20번)이 세션으로 가는지도 함께 본다.
     * 세션 핸드셰이크는 최소 버전을 보지 않는다(D-117)
     */
    protected RunningWebSocket connectSessionRunningWebSocket(String accessToken) {
        return connectSessionRunningWebSocketOn(BASE_URL, accessToken);
    }

    /** 세션 인스턴스를 골라 러닝 WS에 붙는다 — 다른 인스턴스로 다시 붙기를 볼 때 쓴다(프록시 주소를 주면 프록시로). */
    protected RunningWebSocket connectSessionRunningWebSocketOn(String sessionBaseUrl, String accessToken) {
        return RunningWebSocket.connect(HTTP_CLIENT, sessionBaseUrl.replaceFirst("^http", "ws") + "/ws/running",
                accessToken, Map.of());
    }

    protected static String sessionDirectUrl() {
        return SESSION_DIRECT_URL;
    }

    // 두 번째 세션 — E2E_MULTI_INSTANCE=true일 때만 뜬다
    protected static String secondSessionDirectUrl() {
        return System.getenv("E2E_SECOND_SESSION_DIRECT_URL");
    }

    /**
     * 메인 매칭으로 두 사람을 한 방에 묶고, 그 방 번호 · 참가 번호로 방 확정을 세션에 직접 넣는다 — 메인의 확정은
     * 모집 마감 예약(메모리 타이머)에서만 나간다. 시작 시각은 확정에 실을 값이다(지난 시각이면 바로 RUNNING_START가 통과한다).
     * 사진은 첫 사람만 있다({@link #profileImageKeyOf}). 슬롯이 같으면 남의 신청자가 방에 섞이니 테스트마다 다른 슬롯을 쓴다.
     */
    protected long openPairRoomOnSession(TestUser first, TestUser second, LocalDateTime slot, int distanceMeters,
                                         OffsetDateTime startAt) {
        long room = applyMatch(first, slot, distanceMeters);
        if (applyMatch(second, slot, distanceMeters) != room) {
            throw new IllegalStateException("같은 슬롯 · 거리의 두 신청이 한 방에 묶이지 않았습니다: " + slot);
        }
        ArrayNode players = JsonNodeFactory.instance.arrayNode();
        for (TestUser user : List.of(first, second)) {
            ObjectNode player = players.addObject();
            player.put("user_id", user.userId());
            player.put("running_player_id", runningPlayerIdOf(room, user));
            player.put("weight_kg", 68.5);
            ObjectNode profile = player.putObject("profile");
            profile.put("nickname", user.nickname());
            if (user == first) {
                profile.put("profile_image_key", profileImageKeyOf(user));
            } else {
                profile.putNull("profile_image_key");
            }
        }
        OffsetDateTime start = startAt.truncatedTo(ChronoUnit.SECONDS);
        ObjectNode body = contractValue(MATCH_CONFIRMED_FIXTURE);
        body.put("running_room_id", room);
        body.put("start_at", start.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        body.put("matching_closed_at", start.minusMinutes(10).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        body.put("force_finish_at", start.plusHours(6).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        body.put("target_distance", distanceMeters);
        body.set("players", players);

        produceToKafka(contractTopic(MATCH_CONFIRMED_FIXTURE), String.valueOf(room), uuidV7().toString(), body);
        awaitRunningDb("SELECT count(*) FROM running_players WHERE running_room_id = " + room,
                rows -> rows.equals(List.of("2")));
        return room;
    }

    /** 1분 전 시작한 방 — 확정에 실으면 바로 RUNNING_START가 통과한다. */
    protected static OffsetDateTime startedMinuteAgo() {
        return OffsetDateTime.now(ZoneOffset.ofHours(9)).minusMinutes(1);
    }

    /** 사진 key — 서명만 보므로 버킷에 실제 파일은 없어도 된다. */
    protected static String profileImageKeyOf(TestUser user) {
        return "profiles/" + user.userId() + ".png";
    }

    /** 매칭 신청(1-1) — 201이 아니면 던지고, 배정된 방 번호를 돌려준다. */
    protected long applyMatch(TestUser user, LocalDateTime slot, int distanceMeters) {
        Response response = post("/match-rooms", Map.of(
                "scheduledStartAt", slot.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME),
                "targetDistanceMeters", distanceMeters), user.accessToken());
        if (response.status() != 201) {
            throw new IllegalStateException("매칭 신청 실패: status=" + response.status() + ", body=" + response.body());
        }
        return response.number("runningRoomId");
    }

    private long runningPlayerIdOf(long room, TestUser user) {
        List<String> rows = queryMainDb("SELECT p.running_player_id FROM running_room_sessions s "
                + "JOIN running_players p ON p.running_player_id = s.running_player_id "
                + "WHERE s.running_room_id = " + room + " AND s.user_id = '" + user.userId() + "'");
        if (rows.size() != 1) {
            throw new IllegalStateException("메인 참가 행이 하나가 아닙니다: " + rows);
        }
        return Long.parseLong(rows.getFirst().trim());
    }

    // 세션은 이벤트 id도 보내는 쪽 아웃박스처럼 v7로 받는다
    private static UUID uuidV7() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        long msb = (System.currentTimeMillis() << 16) | 0x7000L | (random.nextLong() & 0x0FFFL);
        long lsb = (random.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(msb, lsb);
    }

    /** 혼자 달리기 방을 열고 그 방이 CDC로 세션(러닝 DB)에 닿을 때까지 기다린다. */
    protected long openSoloRoomOnSession(TestUser user) {
        Response opened = post("/running-rooms/solo", Map.of(), user.accessToken());
        if (opened.status() != 201) {
            throw new IllegalStateException("혼자 달리기 방을 열지 못했습니다: status=" + opened.status());
        }
        long runningRoomId = opened.number("runningRoomId");
        awaitRunningDb("SELECT 1 FROM running_rooms WHERE running_room_id = %d".formatted(runningRoomId),
                rows -> !rows.isEmpty());
        return runningRoomId;
    }

    /**
     * 혼자 달리기 한 번을 세션에서 끝내고 그 결과가 메인에 반영될 때까지 기다린다 — 방 번호를 돌려준다.
     * 정북으로 5m씩 2초 간격 61점(300m · 120초)이라 기록 최소 기준(100m · 60초)을 넘는다. 끝낸 뒤에는 솔로 방을 다시 열 수 있다
     */
    protected long finishSoloRunOnSession(TestUser user, LocalDateTime trackStartAt) {
        long runningRoomId = openSoloRoomOnSession(user);
        runSoloOnSession(user, runningRoomId, trackStartAt);
        return runningRoomId;
    }

    /** 이미 세션에 닿은 혼자 달리기 방에서 뛰고 끝낸 뒤, 결과가 메인에 반영될 때까지 기다린다. */
    protected void runSoloOnSession(TestUser user, long runningRoomId, LocalDateTime trackStartAt) {
        try (RunningWebSocket socket = connectSessionRunningWebSocket(user.accessToken())) {
            socket.send("RUNNING_START", Map.of("runningRoomId", runningRoomId));
            socket.await("RUNNING_STARTED");
            for (int from = 0; from < SOLO_POINT_COUNT; from += SOLO_BATCH_SIZE) {
                List<Map<String, Object>> batch = new ArrayList<>();
                for (int sequence = from; sequence < Math.min(from + SOLO_BATCH_SIZE, SOLO_POINT_COUNT); sequence++) {
                    batch.add(soloTrackPoint(trackStartAt, sequence));
                }
                socket.send("RUNNING_LOCATION_UPDATE", Map.of("locations", batch));
            }
            socket.send("RUNNING_FINISH", Map.of("forced", false));
            socket.await("RUNNING_FINISHED", SOLO_FINISH_TIMEOUT);
        }
        // 결과는 세션 아웃박스 → CDC → 메인 inbox로 온다 — 방이 닫히면 기록 사본 · 참가 상태도 같은 트랜잭션에 들어갔다
        List<String> status = awaitMainDb("SELECT status FROM running_rooms WHERE running_room_id = " + runningRoomId,
                rows -> rows.equals(List.of("FINISHED")));
        if (!status.equals(List.of("FINISHED"))) {
            throw new IllegalStateException("혼자 달리기 결과가 메인에 반영되지 않았습니다: " + status);
        }
    }

    // 정북으로 5m씩 2초 간격인 한 점 — 케이던스는 결과의 가중 평균이 그대로 나오게 모두 같다
    protected static Map<String, Object> soloTrackPoint(LocalDateTime trackStartAt, int sequence) {
        Map<String, Object> point = new HashMap<>();
        point.put("sequence", sequence);
        point.put("latitude", 37.5665 + sequence * 5.0 / 111_320.0);
        point.put("longitude", 126.9780);
        point.put("altitudeMeters", 30.0);
        point.put("accuracyMeters", 5.0);
        point.put("speedMetersPerSecond", 2.5);
        point.put("headingDegrees", 0.0);
        point.put("cadenceSpm", SOLO_CADENCE_SPM);
        point.put("currentPaceSecondsPerKm", 400);
        point.put("pauseSegment", 0);
        point.put("recordedAt", trackStartAt.plusSeconds(sequence * 2L).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME));
        return point;
    }

    protected SseStream openMatchStream(String accessToken) {
        return SseStream.open(HTTP_CLIENT, BASE_URL + "/match-rooms/stream", accessToken,
                SUPPORTED_APP_VERSION);
    }

    /** 경로와 앱 버전 헤더를 직접 고른다 — 구버전 앱이 쓰던 옛 스트림 경로를 열 때 쓴다. */
    protected SseStream openSseStream(String path, String accessToken, Map<String, String> headers) {
        return SseStream.open(HTTP_CLIENT, BASE_URL + path, accessToken, headers);
    }

    protected SseStream openAppStream(String accessToken) {
        return SseStream.open(HTTP_CLIENT, BASE_URL + "/app/stream", accessToken,
                SUPPORTED_APP_VERSION);
    }

    /** 메일 인증 → 가입까지만 한다. 액세스 토큰을 돌려준다. */
    protected String signUp(String email, String password) {
        post("/auth/email/verifications", Map.of("email", email));
        Response verified = post("/auth/email/verifications/confirm",
                Map.of("email", email, "code", sentVerificationCode(email)));
        Response signedUp = post("/auth/signup", Map.of(
                "verificationTicket", verified.text("verificationTicket"),
                "password", password));
        return signedUp.text("accessToken");
    }

    /**
     * 메일 인증 → 가입 → 온보딩까지 한 번에 끝낸다.
     * 러닝은 온보딩의 평균 페이스·몸무게가 없으면 시작조차 못 해 대부분의 흐름이 여기서 출발한다.
     */
    protected TestUser signUpAndOnboard() {
        return signUpAndOnboard(330);
    }

    /** 평균 페이스를 정해 온보딩한다 — 페이스로 사람을 고르는 흐름이 다른 테스트의 사용자와 섞이지 않게 한다. */
    protected TestUser signUpAndOnboard(int averagePaceSecondsPerKm) {
        String email = uniqueEmail();
        String password = "Password123!";
        String accessToken = signUp(email, password);
        String nickname = uniqueNickname();
        post("/users/onboarding", Map.of(
                "nickname", nickname,
                "gender", "MALE",
                "birthday", "1998-03-21",
                "averagePaceSecondsPerKm", averagePaceSecondsPerKm,
                "weightKg", new BigDecimal("68.5"),
                "heightCm", new BigDecimal("176.2")
        ), accessToken);
        // userId는 토큰을 파싱하지 않고 API로 받는다 — 서명 검증 없이 sub를 믿을 이유가 없다
        String userId = get("/users/me", accessToken).text("userId");
        return new TestUser(userId, email, password, nickname, accessToken);
    }

    /**
     * 인증 코드는 Redis에 해시로만 남아 되돌릴 수 없다.
     * local 프로필의 LoggingEmailAdapter가 본문째로 찍은 로그에서 회수한다.
     */
    protected String sentVerificationCode(String email) {
        for (int attempt = 0; attempt < CODE_LOOKUP_RETRIES; attempt++) {
            String code = findCode(mainContainerLogs(), email);
            if (code != null) {
                return code;
            }
            sleepBriefly();
        }
        throw new IllegalStateException("앱 로그에서 %s 의 인증 코드를 찾지 못했습니다".formatted(email));
    }

    private static String findCode(String logs, String email) {
        String[] lines = logs.split("\\R");
        // 같은 이메일로 여러 번 보냈다면 가장 마지막 발송을 쓴다
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!lines[i].contains(MAIL_LOG_MARKER) || !lines[i].contains("to=" + email)) {
                continue;
            }
            // 코드는 마커 다음 줄들의 본문에 있다
            for (int j = i + 1; j < Math.min(i + MAIL_BODY_LINES, lines.length); j++) {
                Matcher matcher = VERIFICATION_CODE.matcher(lines[j]);
                if (matcher.find()) {
                    return matcher.group();
                }
            }
        }
        return null;
    }

    /**
     * 사용자 자산 버킷에 객체를 직접 넣는다. presigned URL의 호스트는 컨테이너 안에서만 풀려
     * 테스트가 그 URL로 올릴 수 없다 — 대신 localstack 안에서 같은 key·형식·크기로 올린다.
     * 서버가 반영 때 보는 것은 HeadObject의 크기와 Content-Type뿐이라 판정에는 차이가 없다.
     */
    protected void uploadUserAsset(String key, String contentType, int sizeBytes) {
        // key는 셸 문자열에 섞지 않고 위치 인자로 넘긴다
        String script = "head -c \"$3\" /dev/zero > /tmp/e2e-upload"
                + " && awslocal s3api put-object --bucket \"$E2E_USER_ASSET_BUCKET\""
                + " --key \"$1\" --content-type \"$2\" --body /tmp/e2e-upload > /dev/null";
        runInS3Container(script, key, contentType, String.valueOf(sizeBytes));
    }

    /**
     * 기록 카드 버킷에 사진을 한 번에 올린다(9-1의 SINGLE). 이유는 {@link #uploadUserAsset}과 같다 —
     * 서버가 확정(9-2) 때 보는 것은 HeadObject의 크기와 Content-Type뿐이다.
     */
    protected void uploadRecordCardImage(String key, String contentType, int sizeBytes) {
        String script = "head -c \"$3\" /dev/zero > /tmp/e2e-record-card"
                + " && awslocal s3api put-object --bucket \"$E2E_RECORD_CARD_BUCKET\""
                + " --key \"$1\" --content-type \"$2\" --body /tmp/e2e-record-card > /dev/null";
        runInS3Container(script, key, contentType, String.valueOf(sizeBytes));
    }

    /**
     * 나눠 올리기(9-1의 MULTIPART) 조각 하나를 올린다. 업로드 시작은 서버가 이미 했다 —
     * uploadId는 서버가 준 조각 URL에 실려 온다. 조각을 합치는 것은 확정(9-2)이 한다.
     */
    protected void uploadRecordCardPart(String key, String uploadId, int partNumber, int sizeBytes) {
        String script = "head -c \"$4\" /dev/zero > /tmp/e2e-record-card-part"
                + " && awslocal s3api upload-part --bucket \"$E2E_RECORD_CARD_BUCKET\""
                // uploadId가 '-'로 시작하면 CLI가 옵션으로 읽는다 — '='로 붙여 값으로 넘긴다
                + " --key \"$1\" --upload-id=\"$2\" --part-number \"$3\" --body /tmp/e2e-record-card-part > /dev/null";
        runInS3Container(script, key, uploadId, String.valueOf(partNumber), String.valueOf(sizeBytes));
    }

    private void runInS3Container(String script, String... arguments) {
        List<String> command = new ArrayList<>(List.of("docker", "exec", S3_CONTAINER, "sh", "-c", script, "sh"));
        command.addAll(List.of(arguments));
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (process.waitFor() != 0) {
                throw new IllegalStateException("S3 업로드에 실패했습니다: " + output);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("S3 업로드가 중단되었습니다", e);
        }
    }

    /**
     * API로 만들 수 없는 상태를 DB에 직접 심는다. 매칭 러닝은 예약 슬롯 시각이 돼야 시작돼 E2E 안에서 끝까지 돌 수 없다.
     * 운영처럼 손으로 쓴 SQL이 실제 스키마의 제약을 통과하는지도 함께 확인된다.
     */
    protected void executeMainDb(String sql) {
        runPsql(sql);
    }

    /**
     * API로 볼 수 없는 저장 결과를 DB에서 직접 읽는다 — 행마다 한 줄, 열은 '|'로 잇는다.
     * 응답에 그대로 드러나지 않는 저장값(인앱 알림 행의 payload·읽음·갱신 시각)을 확인할 때 쓴다.
     */
    protected List<String> queryMainDb(String sql) {
        String output = runPsql(sql, "--tuples-only", "--no-align");
        return output.lines().filter(line -> !line.isBlank()).toList();
    }

    /**
     * 러닝 세션 서버의 DB(러닝 DB)를 읽는다 — 세션은 아직 읽기 API가 없어 메인이 보낸 방 확정이 닿았는지를 DB로 본다.
     * 계정 · DB 이름은 컨테이너 안의 환경변수로 풀어 명령줄에 값을 싣지 않는다
     */
    protected List<String> queryRunningDb(String sql) {
        List<String> command = new ArrayList<>(List.of("docker", "exec", "-i", RUNNING_DB_CONTAINER,
                "sh", "-c", "psql --quiet --username=\"$POSTGRES_USER\" --dbname=\"$POSTGRES_DB\" "
                        + "--set ON_ERROR_STOP=1 --tuples-only --no-align --file=-"));
        return execPsql(command, sql).lines().filter(line -> !line.isBlank()).toList();
    }

    /**
     * 러닝 DB를 조건을 만족할 때까지 다시 읽는다 — 끝까지 못 만나면 마지막 결과를 돌려줘 단언이 실패한다.
     * 커넥터 poll · Kafka 전달 · 세션 처리까지 평소 1~2초, CI 러너가 느릴 때를 넉넉히 덮는다
     */
    protected List<String> awaitRunningDb(String sql, Predicate<List<String>> condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        List<String> rows = queryRunningDb(sql);
        while (!condition.test(rows) && System.nanoTime() < deadline) {
            sleepQuietly(Duration.ofMillis(500));
            rows = queryRunningDb(sql);
        }
        return rows;
    }

    /**
     * 메인 DB를 조건을 만족할 때까지 다시 읽는다 — Kafka로 받은 결과가 반영됐는지 본다(끝까지 못 만나면 마지막 결과).
     * 컨슈머 그룹이 처음 붙는 재조정까지 덮도록 러닝 DB 기다리기와 같은 60초를 쓴다
     */
    protected List<String> awaitMainDb(String sql, Predicate<List<String>> condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        List<String> rows = queryMainDb(sql);
        while (!condition.test(rows) && System.nanoTime() < deadline) {
            sleepQuietly(Duration.ofMillis(500));
            rows = queryMainDb(sql);
        }
        return rows;
    }

    // ---------- 지표 — 앱이 /actuator/prometheus로 내놓는 값 ----------

    /** 메인 인스턴스들(두 번째가 떠 있으면 함께)의 같은 시계열을 더한다 — 메시지를 어느 인스턴스가 받을지 모른다. */
    protected static double mainMetric(String name, Map<String, String> tags) {
        double sum = scrapeMetric(APP_DIRECT_URL, name, tags);
        String second = secondBaseUrl();
        return second == null ? sum : sum + scrapeMetric(second, name, tags);
    }

    /**
     * 메인 인스턴스마다 따로 읽는다 — 인스턴스마다 같은 표를 세어 같은 값을 내는 게이지(대조 수 등)는 더하면 인스턴스 수만큼 커진다.
     * 첫 인스턴스부터 차례로, 두 번째가 떠 있을 때만 두 값이다
     */
    protected static List<Double> mainMetricPerInstance(String name, Map<String, String> tags) {
        String second = secondBaseUrl();
        return second == null
                ? List.of(scrapeMetric(APP_DIRECT_URL, name, tags))
                : List.of(scrapeMetric(APP_DIRECT_URL, name, tags), scrapeMetric(second, name, tags));
    }

    protected static double sessionMetric(String name, Map<String, String> tags) {
        return scrapeMetric(SESSION_DIRECT_URL, name, tags);
    }

    /**
     * 지표가 기준값보다 커질 때까지 다시 읽는다 — 끝까지 못 만나면 마지막 값을 돌려줘 단언이 실패한다.
     * 다른 테스트가 같은 시계열을 함께 늘릴 수 있어 '같다'가 아니라 '넘는다'로 본다
     */
    protected static double awaitMetricAbove(DoubleSupplier metric, double baseline) {
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        double value = metric.getAsDouble();
        while (value <= baseline && System.nanoTime() < deadline) {
            sleepQuietly(Duration.ofMillis(500));
            value = metric.getAsDouble();
        }
        return value;
    }

    /**
     * 대조 창의 같은 kind 게이지가 메인의 모든 인스턴스와 세션에서 같아질 때까지 기다린다(D-131) — 다른 테스트가 같은 때
     * 기록을 만들어도 결국 같아진다. 인스턴스마다 같은 표를 세는 게이지라 더하지 않는다. 끝까지 다르면 false다
     */
    protected static boolean awaitReconciled(String kind) {
        Map<String, String> tags = Map.of("kind", kind);
        long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
        while (System.nanoTime() < deadline) {
            double session = sessionMetric(RECONCILE_COUNT, tags);
            if (mainMetricPerInstance(RECONCILE_COUNT, tags).stream().allMatch(main -> main == session)) {
                return true;
            }
            sleepQuietly(Duration.ofMillis(500));
        }
        return false;
    }

    /**
     * {@link #awaitReconciled}가 실패했을 때 붙일 진단 — 두 수와, 창 안에서 어느 한쪽에만 있는 것을 보여 원인이 된 테스트를 찾게 한다.
     * 기록 · 조각 · 구간은 기록 번호(세션 번호를 메인이 그대로 쓴다)로, 콤보는 두 DB가 번호를 따로 매기므로(D-92) 자연키로 견준다
     */
    protected String reconcileMismatch(String kind) {
        Map<String, String> tags = Map.of("kind", kind);
        List<String> running;
        List<String> main;
        if ("combos".equals(kind)) {
            String key = "c.running_room_id || ':' || c.first_user_id || ':' || c.second_user_id || ':' || c.segment_number";
            running = queryRunningDb("SELECT " + key + " FROM running_combos c WHERE c.end_at >= " + RECONCILE_WINDOW
                    + " ORDER BY 1");
            main = queryMainDb("SELECT " + key + " FROM running_combos c WHERE c.end_at >= " + RECONCILE_WINDOW
                    + " AND EXISTS (SELECT 1 FROM running_records r WHERE r.running_room_id = c.running_room_id"
                    + " AND r.running_record_id >= 1000000) ORDER BY 1");
        } else {
            running = queryRunningDb("SELECT running_record_id FROM running_records WHERE end_at >= " + RECONCILE_WINDOW
                    + " ORDER BY 1");
            main = queryMainDb("SELECT running_record_id FROM running_records WHERE running_record_id >= 1000000"
                    + " AND end_at >= " + RECONCILE_WINDOW + " ORDER BY 1");
        }
        return "대조 창의 %s 수가 두 DB에서 다르다 — 세션 %s · 메인(인스턴스별) %s, 러닝 DB에만 있는 것 %s, 메인에만 있는 것 %s"
                .formatted(kind, sessionMetric(RECONCILE_COUNT, tags), mainMetricPerInstance(RECONCILE_COUNT, tags),
                        running.stream().filter(id -> !main.contains(id)).toList(),
                        main.stream().filter(id -> !running.contains(id)).toList());
    }

    // 이름이 같고 주어진 태그를 모두 가진 시계열의 합 — 없으면 0(아직 한 번도 기록하지 않았다)
    private static double scrapeMetric(String baseUrl, String name, Map<String, String> tags) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + PROMETHEUS_PATH))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        HttpResponse<String> response = send(request);
        if (response.statusCode() != 200) {
            throw new IllegalStateException("지표를 읽지 못함 - url=" + baseUrl + ", status=" + response.statusCode());
        }
        return response.body().lines()
                .filter(line -> line.startsWith(name + "{") || line.startsWith(name + " "))
                .filter(line -> tags.entrySet().stream()
                        .allMatch(tag -> line.contains(tag.getKey() + "=\"" + tag.getValue() + "\"")))
                .mapToDouble(line -> parseSample(line.substring(line.lastIndexOf(' ') + 1)))
                .sum();
    }

    // Prometheus 표기의 무한대(+Inf · -Inf)는 Double.parseDouble이 읽지 못한다 — 게이지가 '없음'을 +Inf로 낸다(D-129)
    private static double parseSample(String value) {
        return switch (value) {
            case "+Inf" -> Double.POSITIVE_INFINITY;
            case "-Inf" -> Double.NEGATIVE_INFINITY;
            default -> Double.parseDouble(value);
        };
    }

    private String runPsql(String sql, String... options) {
        List<String> command = new ArrayList<>(List.of("docker", "exec", "-i", POSTGRES_CONTAINER,
                "psql", "--quiet", "--username=runiverse", "--dbname=runiverse_e2e",
                "--set", "ON_ERROR_STOP=1"));
        command.addAll(List.of(options));
        command.add("--file=-");
        return execPsql(command, sql);
    }

    private String execPsql(List<String> command, String sql) {
        return runWithInput(command, sql, "SQL 실행");
    }

    /**
     * 계약 픽스처의 본문(value)을 고칠 수 있는 사본으로 읽는다 — "running-room.confirmed/solo".
     * 방 번호 · 시각처럼 실행마다 달라야 하는 값은 테스트가 바꿔 넣는다
     */
    protected static ObjectNode contractValue(String name) {
        JsonNode value = contract(name).get("value");
        if (value == null || !value.isObject()) {
            throw new IllegalStateException("계약 픽스처에 value가 없습니다: " + name);
        }
        return (ObjectNode) value.deepCopy();
    }

    /** 계약 픽스처의 토픽에 E2E 환경 접두어(test.)를 붙인다 — 토픽 이름도 픽스처가 정본이다. */
    protected static String contractTopic(String name) {
        JsonNode topic = contract(name).get("topic");
        if (topic == null || !topic.isTextual()) {
            throw new IllegalStateException("계약 픽스처에 topic이 없습니다: " + name);
        }
        return "test." + topic.asText();
    }

    private static JsonNode contract(String name) {
        Path path = CONTRACTS_DIR.resolve("kafka").resolve(name + ".json");
        try {
            return OBJECT_MAPPER.readTree(Files.readString(path));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Kafka에 메시지 하나를 직접 넣는다 — 헤더 id · key · 본문. 보내는 쪽이 아직 없는 이벤트나
     * 같은 이벤트를 다시 보내는 경우(최소 한 번 전달)를 만든다. 브로커 컨테이너 안의 콘솔 프로듀서를 쓴다
     */
    protected void produceToKafka(String topic, String key, String eventId, JsonNode body) {
        // 한 줄 = 헤더 \t key \t 본문 — 본문은 줄바꿈 · 탭 없는 한 줄 JSON이어야 한다
        String line = "id:" + eventId + "\t" + key + "\t" + toJson(body) + "\n";
        runWithInput(List.of("docker", "exec", "-i", KAFKA_CONTAINER,
                "/opt/kafka/bin/kafka-console-producer.sh", "--bootstrap-server", "localhost:9092",
                "--topic", topic, "--property", "parse.headers=true", "--property", "parse.key=true",
                "--producer-property", "acks=all"), line, "Kafka 메시지 넣기");
    }

    /**
     * Redis에 명령 하나를 보낸다 — 인스턴스 사이에 나누는 상태(끝내기 임대 등)를 심거나 지울 때 쓴다.
     * 비밀번호는 컨테이너 안의 환경변수로만 넘겨 명령줄에 남기지 않는다
     */
    protected String mainRedisCommand(String... arguments) {
        List<String> command = new ArrayList<>(List.of("docker", "exec", REDIS_CONTAINER, "sh", "-c",
                "redis-cli --no-auth-warning -a \"$REDIS_PASSWORD\" \"$@\"", "sh"));
        command.addAll(List.of(arguments));
        return run(command, "Redis 명령");
    }

    /**
     * 두 번째 인스턴스를 정지 신호(SIGTERM)로 내렸다 다시 띄우고 health가 응답할 때까지 기다린다.
     * 계획 종료(graceful)와 기동 때 예약 복구를 E2E에서 일으키는 유일한 방법이다
     */
    protected void restartSecondInstance(Duration startupTimeout) {
        run(List.of("docker", "restart", "--time", "30", SECOND_APP_CONTAINER), "두 번째 인스턴스 재시작");
        long deadline = System.nanoTime() + startupTimeout.toNanos();
        while (System.nanoTime() < deadline) {
            try {
                if (getOn(secondBaseUrl(), "/actuator/health", null).status() == 200) {
                    return;
                }
            } catch (RuntimeException ignored) {
                // 아직 포트가 열리지 않았다 — 다시 본다
            }
            sleepQuietly(Duration.ofSeconds(1));
        }
        throw new IllegalStateException("두 번째 인스턴스가 %s 안에 다시 뜨지 않았습니다".formatted(startupTimeout));
    }

    protected static String secondContainerLogs() {
        return run(List.of("docker", "logs", SECOND_APP_CONTAINER), "두 번째 인스턴스 로그");
    }

    private static void sleepQuietly(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("대기가 중단되었습니다", e);
        }
    }

    private static String runWithInput(List<String> command, String input, String what) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            process.getOutputStream().write(input.getBytes(StandardCharsets.UTF_8));
            process.getOutputStream().close();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (process.waitFor() != 0) {
                throw new IllegalStateException(what + "에 실패했습니다: " + output);
            }
            return output;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(what + " 중 중단되었습니다", e);
        }
    }

    private static String run(List<String> command, String what) {
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (process.waitFor() != 0) {
                throw new IllegalStateException(what + "에 실패했습니다: " + output);
            }
            return output;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(what + "가 중단되었습니다", e);
        }
    }

    /** 응답·DB에 남지 않는 결과(local 프로필 발송 어댑터가 찍은 푸시)를 앱 로그에서 읽는다. */
    protected static String mainContainerLogs() {
        try {
            Process process = new ProcessBuilder("docker", "logs", APP_CONTAINER)
                    .redirectErrorStream(true)
                    .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            process.waitFor();
            return output;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("앱 로그를 읽지 못했습니다", e);
        }
    }

    private static HttpResponse<String> send(HttpRequest request) {
        try {
            return HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("요청이 중단되었습니다", e);
        }
    }

    private static String toJson(Object value) {
        try {
            return OBJECT_MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("요청 직렬화에 실패했습니다", e);
        }
    }

    private static Map<String, Object> parse(String body) {
        // 204처럼 본문이 없는 응답도 있다
        if (body == null || body.isBlank()) {
            return Map.of();
        }
        try {
            return OBJECT_MAPPER.readValue(body, new TypeReference<Map<String, Object>>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("응답이 JSON이 아닙니다: " + body, e);
        }
    }

    private static String shortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private static void sleepBriefly() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
