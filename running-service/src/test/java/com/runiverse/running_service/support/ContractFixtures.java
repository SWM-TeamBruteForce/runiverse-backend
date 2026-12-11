package com.runiverse.running_service.support;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

// 서비스 사이 Kafka 계약 픽스처 — 저장소 루트 contracts/의 파일을 읽는다.
// 세션 테스트에도 같은 도우미가 있다(보내는 쪽은 본문 비교, 받는 쪽은 메시지 만들기). 저장소를 나누면 공개 픽스처 패키지로 바뀐다
public final class ContractFixtures {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private ContractFixtures() {
    }

    // "running-room.confirmed/match" → kafka/running-room.confirmed/match.json
    public static Fixture load(String name) {
        String path = "kafka/" + name + ".json";
        try (InputStream in = ContractFixtures.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalArgumentException("계약 픽스처 없음: " + path);
            }
            JsonNode root = MAPPER.readTree(in);
            return new Fixture(root.required("topic").asString(), root.required("key").asString(),
                    root.required("headers").required("id").asString(), root.required("value"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // topic은 환경 접두어를 뺀 이름이다 — 테스트가 자기 환경 접두어를 붙인다
    public record Fixture(String topic, String key, String eventId, JsonNode value) {

        public String valueJson() {
            return MAPPER.writeValueAsString(value);
        }

        // 변형 메시지를 만들 때 쓴다 — 원본은 바뀌지 않는다
        public ObjectNode valueCopy() {
            return (ObjectNode) value.deepCopy();
        }

        // 픽스처 그대로의 메시지 — 헤더 id · key · 본문
        public ConsumerRecord<String, String> record(String envPrefix) {
            return record(envPrefix, key, valueJson(), eventId);
        }

        // key · 본문 · 헤더 id를 바꾼 메시지 — eventId가 null이면 헤더를 붙이지 않는다
        public ConsumerRecord<String, String> record(String envPrefix, String key, String body, String eventId) {
            ConsumerRecord<String, String> record = new ConsumerRecord<>(envPrefix + topic, 0, 3L, key, body);
            if (eventId != null) {
                record.headers().add("id", eventId.getBytes(StandardCharsets.UTF_8));
            }
            return record;
        }
    }

    public static String json(JsonNode node) {
        return MAPPER.writeValueAsString(node);
    }
}
