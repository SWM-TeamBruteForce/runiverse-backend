package com.runiverse.running_service.unit_test.infrastructure.kafka;

import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import org.hibernate.annotations.Check;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

// DB CHECK는 단위 테스트가 DB를 띄우지 않아 직접 볼 수 없다 — 엔티티의 @Check 식을 읽어 토픽 정규식과 종류 목록을 확인한다.
// 빠지면 아웃박스 INSERT가 CHECK에 걸려 업무 트랜잭션이 롤백된다(500)
@DisplayName("아웃박스 엔티티 CHECK 단위 테스트")
class OutboxEventJpaEntityTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "test.record-card.music.requested",
            "prod.running-room.confirmed",
            "dev.user.changed"
    })
    @DisplayName("보내는 토픽은 세 환경 모두 토픽 CHECK를 지난다")
    void allowsTopics(String topic) {
        assertThat(topicPattern().matcher(topic).matches()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "stage.user.changed",
            "test.running-room.result",
            "test.user.changedX",
            "test.userXchanged"
    })
    @DisplayName("모르는 환경 · 받는 토픽 · 비슷한 이름은 막는다 — 점은 글자 그대로다")
    void rejectsOtherTopics(String topic) {
        assertThat(topicPattern().matcher(topic).matches()).isFalse();
    }

    @Test
    @DisplayName("종류 CHECK는 enum 값을 모두 담는다")
    void aggregateTypesMatchEnum() {
        String constraint = check("ck_outbox_event_aggregate_type");

        for (AggregateType type : AggregateType.values()) {
            assertThat(constraint).contains("'" + type.name() + "'");
        }
    }

    // topic ~ '…' 의 따옴표 안을 꺼낸다 — 이 식은 Postgres와 Java 정규식이 같게 읽는다
    private static Pattern topicPattern() {
        Matcher matcher = Pattern.compile("topic ~ '(.*)'").matcher(check("ck_outbox_event_topic"));
        assertThat(matcher.matches()).isTrue();
        return Pattern.compile(matcher.group(1));
    }

    private static String check(String name) {
        return Arrays.stream(OutboxEventJpaEntity.class.getAnnotationsByType(Check.class))
                .filter(check -> check.name().equals(name))
                .findFirst()
                .orElseThrow()
                .constraints();
    }
}
