package com.runiverse.running_service.support;

import com.runiverse.running_service.application.running.common.CalorieCalculator;
import com.runiverse.running_service.application.running.common.FilteredTrack;
import com.runiverse.running_service.application.running.common.RunningFinishProperties;
import com.runiverse.running_service.application.running.common.TrackAnalysis;
import com.runiverse.running_service.application.running.common.TrackFilterProperties;
import com.runiverse.running_service.application.running.port.out.TrackPoint;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

// 골든 트랙 픽스처 — 저장소 루트 contracts/golden-tracks/의 입력과 기대값을 읽는다.
// 세션 테스트에도 같은 도우미가 있다. 기대값은 옛 엔진(메인)으로만 만든다 — 세션은 읽기만 한다
public final class GoldenTracks {

    private static final String ROOT = "golden-tracks/";
    // 기대값을 다시 쓸 저장소 경로 — Gradle 테스트의 작업 디렉터리(running-service/) 기준
    private static final Path SOURCE_ROOT = Path.of("..", "contracts", "golden-tracks");
    // 운영 서버의 벽시계 시간대 — 좌표 시각(epoch 초)을 LocalDateTime으로 바꿀 때 쓴다
    private static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .build();

    private GoldenTracks() {
    }

    public static List<String> scenarios() {
        return read(ROOT + "scenarios.txt").lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .toList();
    }

    public static Scenario load(String name) {
        JsonNode root = MAPPER.readTree(read(ROOT + name + "/input.json"));
        return new Scenario(name,
                root.required("targetDistanceMeters").asInt(),
                new BigDecimal(root.required("weightKg").asString()),
                points(root.required("track")));
    }

    // 기대값이 아직 없으면 빈 값 — 메인이 GOLDEN_UPDATE로 처음 만든다
    public static Optional<String> expected(String name) {
        String path = ROOT + name + "/expected.json";
        if (GoldenTracks.class.getClassLoader().getResource(path) == null) {
            return Optional.empty();
        }
        return Optional.of(read(path));
    }

    public static void writeExpected(String name, String json) {
        try {
            Files.writeString(SOURCE_ROOT.resolve(name).resolve("expected.json"), json, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // 배포 설정 그대로 — 이 앱의 application.properties를 운영과 같은 바인딩으로 읽는다.
    // 두 앱의 엔진 설정값이 갈라져도 골든 비교가 깨진다
    public static TrackFilterProperties trackFilterProperties() {
        return binder().bind("running-track-filter", TrackFilterProperties.class).get();
    }

    public static RunningFinishProperties runningFinishProperties() {
        return binder().bind("running-finish", RunningFinishProperties.class).get();
    }

    // 비교할 결과 — 필터 요약과 기록에 들어갈 값 전부(거리·시간·페이스·고도·칼로리·경로 조각·구간)
    public static String toJson(FilteredTrack filtered, Optional<TrackAnalysis> analysis, BigDecimal weightKg) {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode filter = root.putObject("filter");
        filter.put("pointCount", filtered.points().size());
        filter.put("breakEdgeCount", countTrue(filtered.breakEdges()));
        filter.set("summary", MAPPER.valueToTree(filtered.summary()));
        if (analysis.isEmpty()) {
            root.putNull("analysis");
        } else {
            TrackAnalysis result = analysis.get();
            ObjectNode node = MAPPER.valueToTree(result);
            // 기록의 총 칼로리는 구간 합이 아니라 확정 거리·시간으로 다시 낸다(RunningFinishSteps와 같다)
            node.put("totalCalories", CalorieCalculator.kcal(
                    result.avgPaceSecondsPerKm(), result.totalDurationSeconds(), weightKg));
            root.set("analysis", node);
        }
        return MAPPER.writeValueAsString(root) + "\n";
    }

    private static List<TrackPoint> points(JsonNode track) {
        int version = track.required("schemaVersion").asInt();
        List<String> fields = new ArrayList<>();
        track.required("fields").forEach(field -> fields.add(field.asString()));
        if (version != TrackPoint.SCHEMA_VERSION || !fields.equals(TrackPoint.COMPACT_FIELDS)) {
            throw new IllegalArgumentException("골든 트랙 형식이 TrackPoint와 다름: schemaVersion=" + version);
        }
        List<TrackPoint> points = new ArrayList<>();
        for (JsonNode p : track.required("points")) {
            points.add(new TrackPoint(
                    p.get(0).asLong(),
                    p.get(1).asDouble(),
                    p.get(2).asDouble(),
                    p.get(3).isNull() ? null : p.get(3).asDouble(),
                    p.get(4).asDouble(),
                    p.get(5).isNull() ? null : p.get(5).asDouble(),
                    p.get(6).isNull() ? null : p.get(6).asDouble(),
                    p.get(7).isNull() ? null : p.get(7).asInt(),
                    p.get(8).isNull() ? null : p.get(8).asInt(),
                    LocalDateTime.ofInstant(Instant.ofEpochSecond(p.get(9).asLong()), ZONE),
                    p.get(10).asInt()));
        }
        return points;
    }

    private static Binder binder() {
        Properties properties = new Properties();
        try (InputStream in = GoldenTracks.class.getClassLoader().getResourceAsStream("application.properties")) {
            properties.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Binder(new MapConfigurationPropertySource(properties));
    }

    private static int countTrue(boolean[] values) {
        int count = 0;
        for (boolean value : values) {
            if (value) {
                count++;
            }
        }
        return count;
    }

    private static String read(String path) {
        try (InputStream in = GoldenTracks.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalArgumentException("골든 트랙 픽스처 없음: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public record Scenario(String name, int targetDistanceMeters, BigDecimal weightKg, List<TrackPoint> points) {
    }
}
