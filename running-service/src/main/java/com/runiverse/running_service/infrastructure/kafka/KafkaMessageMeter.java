package com.runiverse.running_service.infrastructure.kafka;

import io.micrometer.core.instrument.MeterRegistry;

import java.util.Map;

// 받은 Kafka 메시지를 runiverse.kafka.messages로 센다 — 건너뛰거나 보관한 메시지에 알람을 건다(D-51).
// 한 메시지는 마지막 결과로 한 번만 센다 — 잠깐 생긴 문제로 다시 받는 동안은 세지 않는다
public class KafkaMessageMeter {

    private static final String NAME = "runiverse.kafka.messages";
    private static final String SUCCESS = "success";
    private static final String FAILURE = "failure";
    private static final String NO_REASON = "none";
    // 구독하는 토픽만 온다 — 목록 밖은 묶어서 태그 값이 늘지 않게 한다
    private static final String UNKNOWN = "unknown";
    private static final String COMMON = "common";
    // 토픽(환경 접두어를 뺀 이름) → 처리한 기능 패키지
    private static final Map<String, String> DOMAINS = Map.of(
            "running-room.result", "running",
            "account-cleanup.completed", "user",
            "record-card.music.generated", "recordcard"
    );

    // 넘긴 까닭 — 보관 표에 남겼는지, 로그만 남겼는지
    public enum Reason {
        ARCHIVED, SKIPPED
    }

    private final MeterRegistry meterRegistry;
    private final String envPrefix;

    public KafkaMessageMeter(MeterRegistry meterRegistry, KafkaNamingProperties naming) {
        this.meterRegistry = meterRegistry;
        this.envPrefix = naming.topic("");
    }

    public void success(String topic) {
        count(topic, SUCCESS, NO_REASON);
    }

    public void failure(String topic, Reason reason) {
        count(topic, FAILURE, reason.name());
    }

    private void count(String topic, String result, String reason) {
        String event = event(topic);
        meterRegistry.counter(NAME,
                "domain", DOMAINS.getOrDefault(event, COMMON),
                "event", DOMAINS.containsKey(event) ? event : UNKNOWN,
                "result", result,
                "reason", reason).increment();
    }

    // test.running-room.result → running-room.result
    private String event(String topic) {
        return topic != null && topic.startsWith(envPrefix) ? topic.substring(envPrefix.length()) : UNKNOWN;
    }
}
