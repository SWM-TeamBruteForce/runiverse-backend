package com.runiverse.running_service.unit_test.user.presentation;

import com.runiverse.running_service.application.user.port.in.CompleteAccountDeletionUsecase;
import com.runiverse.running_service.presentation.user.kafka.AccountCleanupCompletedListener;
import com.runiverse.running_service.presentation.user.kafka.AccountCleanupCompletedMessageMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.support.ResourcePropertySource;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

// @ConditionalOnBooleanProperty는 단위 테스트로는 안 보여서 작은 컨텍스트에 리스너만 올려 실제로 평가한다.
// 토픽 · 권한이 없는 환경에서 리스너가 뜨면 앱이 기동하지 않아(missing-topics-fatal) 두 설정이 모두 켜졌을 때만 떠야 한다(D-110 2)
@DisplayName("탈퇴 정리 완료 리스너 빈 조건 테스트")
class AccountCleanupCompletedListenerWiringTest {

    @ParameterizedTest(name = "kafka.consumer.enabled={0}, account-cleanup.enabled={1} → 생성={2}")
    @CsvSource(nullValues = "-", value = {
            // 기본값(application.properties)은 꺼짐 — 토픽 · 권한이 없는 지금 test · prod가 이 줄이다
            "true,  -,     false",
            "true,  true,  true",
            "true,  false, false",
            // 빈 값은 꺼짐으로 읽힌다 — .env에 값 없이 키만 두면 꺼진다
            "true,  '',    false",
            // 구독 전체가 꺼지면 이 설정만 켜도 뜨지 않는다 — 오류 처리기(KafkaConsumerConfig)도 없다
            "false, true,  false",
            "false, -,     false"
    })
    @DisplayName("구독과 정리 완료 리스너 설정이 둘 다 켜졌을 때만 리스너가 생긴다")
    void createdOnlyWhenBothEnabled(boolean kafkaConsumerEnabled, String accountCleanupEnabled, boolean expected)
            throws IOException {
        try (AnnotationConfigApplicationContext context = context(kafkaConsumerEnabled, accountCleanupEnabled)) {
            assertThat(context.getBeanNamesForType(AccountCleanupCompletedListener.class)).hasSize(expected ? 1 : 0);
        }
    }

    private static AnnotationConfigApplicationContext context(boolean kafkaConsumerEnabled,
                                                              String accountCleanupEnabled) throws IOException {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        Map<String, Object> properties = new HashMap<>();
        properties.put("kafka.consumer.enabled", String.valueOf(kafkaConsumerEnabled));
        if (accountCleanupEnabled != null) {
            properties.put("kafka.consumer.account-cleanup.enabled", accountCleanupEnabled);
        }
        MutablePropertySources sources = context.getEnvironment().getPropertySources();
        // 설정을 주지 않은 줄은 application.properties의 실제 기본값을 읽는다 — 개발자 셸의 환경 변수·시스템 속성이 끼어들지 않게 뺀다
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addFirst(new MapPropertySource("test", properties));
        sources.addLast(new ResourcePropertySource("classpath:application.properties"));

        context.registerBean(AccountCleanupCompletedMessageMapper.class,
                () -> mock(AccountCleanupCompletedMessageMapper.class));
        context.registerBean(CompleteAccountDeletionUsecase.class, () -> mock(CompleteAccountDeletionUsecase.class));
        context.register(AccountCleanupCompletedListener.class);
        context.refresh();
        return context;
    }
}
