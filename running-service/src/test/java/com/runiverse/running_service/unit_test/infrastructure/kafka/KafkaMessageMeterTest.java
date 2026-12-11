package com.runiverse.running_service.unit_test.infrastructure.kafka;

import com.runiverse.running_service.infrastructure.kafka.KafkaMessageMeter;
import com.runiverse.running_service.infrastructure.kafka.KafkaNamingProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("받은 Kafka 메시지 집계 단위 테스트")
class KafkaMessageMeterTest {

    private static final String MESSAGES = "runiverse.kafka.messages";

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final KafkaMessageMeter meter =
            new KafkaMessageMeter(registry, new KafkaNamingProperties(KafkaNamingProperties.Env.TEST));

    private double count(String domain, String event, String result, String reason) {
        return registry.get(MESSAGES).tag("domain", domain).tag("event", event).tag("result", result)
                .tag("reason", reason).counter().count();
    }

    @Test
    @DisplayName("성공은 환경 접두어를 뺀 토픽과 처리한 기능 패키지로 센다")
    void countsSuccessByEvent() {
        // when
        meter.success("test.running-room.result");
        meter.success("test.record-card.music.generated");

        // then
        assertThat(count("running", "running-room.result", "success", "none")).isEqualTo(1.0);
        assertThat(count("recordcard", "record-card.music.generated", "success", "none")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("실패는 보관했는지 건너뛰었는지를 까닭으로 센다")
    void countsFailureByReason() {
        // when
        meter.failure("test.running-room.result", KafkaMessageMeter.Reason.ARCHIVED);
        meter.failure("test.record-card.music.generated", KafkaMessageMeter.Reason.SKIPPED);

        // then
        assertThat(count("running", "running-room.result", "failure", "ARCHIVED")).isEqualTo(1.0);
        assertThat(count("recordcard", "record-card.music.generated", "failure", "SKIPPED")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("구독 목록 밖 토픽이나 다른 환경 토픽은 하나로 묶는다 — 태그 값이 늘지 않게")
    void groupsUnknownTopics() {
        // when
        meter.success("test.something.else");
        meter.success("prod.running-room.result");
        meter.failure(null, KafkaMessageMeter.Reason.SKIPPED);

        // then
        assertThat(count("common", "unknown", "success", "none")).isEqualTo(2.0);
        assertThat(count("common", "unknown", "failure", "SKIPPED")).isEqualTo(1.0);
    }
}
