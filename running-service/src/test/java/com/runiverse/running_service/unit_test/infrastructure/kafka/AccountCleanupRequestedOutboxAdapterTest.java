package com.runiverse.running_service.unit_test.infrastructure.kafka;

import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.infrastructure.kafka.KafkaNamingProperties;
import com.runiverse.running_service.infrastructure.kafka.KafkaNamingProperties.Env;
import com.runiverse.running_service.infrastructure.kafka.outbox.AccountCleanupRequestedOutboxAdapter;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventWriter;
import com.runiverse.running_service.support.ContractFixtures;
import com.runiverse.running_service.support.ContractFixtures.Fixture;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.skyscreamer.jsonassert.Customization;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.skyscreamer.jsonassert.comparator.CustomComparator;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 정리 요청 아웃박스 어댑터 단위 테스트")
class AccountCleanupRequestedOutboxAdapterTest {

    private static final Fixture REQUESTED = ContractFixtures.load("account-cleanup.requested/requested");

    private static final UUID SAGA_ID = UUID.fromString("01a0f2d5-0000-7000-8000-000000000d01");
    private static final UUID USER_ID = UUID.fromString("01a0f2d4-6180-7000-8000-446655440000");
    private static final LocalDateTime REQUESTED_AT = LocalDateTime.of(2026, 12, 1, 21, 30);

    @Mock
    private EntityManager entityManager;

    private AccountCleanupRequestedOutboxAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new AccountCleanupRequestedOutboxAdapter(
                new OutboxEventWriter(entityManager, new KafkaNamingProperties(Env.TEST)));
    }

    @Test
    @DisplayName("계약 픽스처의 토픽에 사용자 ID를 key로 쓴다")
    void writesToContractTopic() {
        // when
        adapter.publish(SAGA_ID, new UserId(USER_ID), REQUESTED_AT);

        // then -> 같은 사용자의 사용자 변경(14-2)과 같은 키라 파티션 순서를 함께 따른다
        OutboxEventJpaEntity event = persisted();
        assertThat(event.getTopic()).isEqualTo("test." + REQUESTED.topic());
        assertThat(event.getAggregateType()).isEqualTo(AggregateType.USER);
        assertThat(event.getAggregateId()).isEqualTo(REQUESTED.key());
    }

    @Test
    @DisplayName("본문이 계약 픽스처와 같다 — 요청 시각은 값 대신 형식만 본다")
    void payloadEqualsContract() throws Exception {
        // when
        adapter.publish(SAGA_ID, new UserId(USER_ID), REQUESTED_AT);

        // then -> 키가 더 있거나 빠지면 실패한다. 오프셋은 JVM 시간대를 따라 값은 보지 않는다
        Map<String, Object> payload = persisted().getPayload();
        JSONAssert.assertEquals(REQUESTED.valueJson(), JsonMapper.builder().build().writeValueAsString(payload),
                new CustomComparator(JSONCompareMode.STRICT,
                        new Customization("requested_at", (expected, actual) -> true)));
        assertThat((String) payload.get("requested_at"))
                .matches("2026-12-01T21:30:00[+-]\\d{2}:\\d{2}");
    }

    private OutboxEventJpaEntity persisted() {
        ArgumentCaptor<OutboxEventJpaEntity> captor = ArgumentCaptor.forClass(OutboxEventJpaEntity.class);
        verify(entityManager).persist(captor.capture());
        return captor.getValue();
    }
}
