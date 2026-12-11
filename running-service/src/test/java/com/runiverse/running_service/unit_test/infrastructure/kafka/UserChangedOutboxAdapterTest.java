package com.runiverse.running_service.unit_test.infrastructure.kafka;

import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.infrastructure.kafka.KafkaNamingProperties;
import com.runiverse.running_service.infrastructure.kafka.KafkaNamingProperties.Env;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventWriter;
import com.runiverse.running_service.infrastructure.kafka.outbox.UserChangedOutboxAdapter;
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

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("사용자 변경 아웃박스 어댑터 단위 테스트")
class UserChangedOutboxAdapterTest {

    private static final Fixture CHANGED = ContractFixtures.load("user.changed/changed");
    private static final Fixture DELETED = ContractFixtures.load("user.changed/deleted");

    private static final UUID USER_ID = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");
    private static final String PROFILE_IMAGE_KEY =
            "profiles/01a0f2d4-6180-7000-8000-446655440015/01a0f2d5-2b3c-7000-8000-000000000a02.jpg";

    @Mock
    private EntityManager entityManager;

    private UserChangedOutboxAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new UserChangedOutboxAdapter(
                new OutboxEventWriter(entityManager, new KafkaNamingProperties(Env.TEST)));
    }

    @Test
    @DisplayName("계약 픽스처의 토픽에 사용자 ID를 key로 쓴다")
    void writesToContractTopic() {
        // when
        adapter.publishChanged(new UserId(USER_ID), "새닉네임", PROFILE_IMAGE_KEY);

        // then
        OutboxEventJpaEntity event = persisted();
        assertThat(event.getTopic()).isEqualTo("test." + CHANGED.topic());
        assertThat(event.getAggregateType()).isEqualTo(AggregateType.USER);
        assertThat(event.getAggregateId()).isEqualTo(CHANGED.key());
    }

    @Test
    @DisplayName("본문이 계약 픽스처와 같다 — 바뀐 시각은 값 대신 형식만 본다")
    void payloadEqualsContract() throws Exception {
        // when
        adapter.publishChanged(new UserId(USER_ID), "새닉네임", PROFILE_IMAGE_KEY);

        // then — 키가 더 있거나 빠지면 실패한다. changed_at도 키는 있어야 한다
        Map<String, Object> payload = persisted().getPayload();
        JSONAssert.assertEquals(CHANGED.valueJson(), JsonMapper.builder().build().writeValueAsString(payload),
                new CustomComparator(JSONCompareMode.STRICT, new Customization("changed_at", (expected, actual) -> true)));
        assertThat((String) payload.get("changed_at"))
                .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}[+-]\\d{2}:\\d{2}");
    }

    @Test
    @DisplayName("사진이 없으면 profile_image_key 키를 빼지 않고 null로 싣는다")
    void keepsNullImageKey() {
        // when
        adapter.publishChanged(new UserId(USER_ID), "새닉네임", null);

        // then
        @SuppressWarnings("unchecked")
        Map<String, Object> profile = (Map<String, Object>) persisted().getPayload().get("profile");
        assertThat(profile).containsEntry("profile_image_key", null);
    }

    @Test
    @DisplayName("삭제 본문이 계약 픽스처와 같다 — deleted true · profile null, 바뀐 시각은 형식만 본다")
    void deletedPayloadEqualsContract() throws Exception {
        // when
        adapter.publishDeleted(new UserId(USER_ID));

        // then
        OutboxEventJpaEntity event = persisted();
        assertThat(event.getTopic()).isEqualTo("test." + DELETED.topic());
        assertThat(event.getAggregateId()).isEqualTo(DELETED.key());
        Map<String, Object> payload = event.getPayload();
        JSONAssert.assertEquals(DELETED.valueJson(), JsonMapper.builder().build().writeValueAsString(payload),
                new CustomComparator(JSONCompareMode.STRICT, new Customization("changed_at", (expected, actual) -> true)));
        assertThat((String) payload.get("changed_at"))
                .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}[+-]\\d{2}:\\d{2}");
    }

    private OutboxEventJpaEntity persisted() {
        ArgumentCaptor<OutboxEventJpaEntity> captor = ArgumentCaptor.forClass(OutboxEventJpaEntity.class);
        verify(entityManager).persist(captor.capture());
        return captor.getValue();
    }
}
