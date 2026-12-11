package com.runiverse.running_session.unit_test.running.presentation;

import com.runiverse.running_session.application.running.command.accountcleanup.CleanUpAccountCommand;
import com.runiverse.running_session.application.running.port.in.CleanUpAccountUsecase;
import com.runiverse.running_session.presentation.running.kafka.AccountCleanupRequestedListener;
import com.runiverse.running_session.presentation.running.kafka.AccountCleanupRequestedMessageMapper;
import com.runiverse.running_session.support.ContractFixtures.Fixture;
import com.runiverse.running_session.support.ContractFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 정리 요청 리스너 단위 테스트")
class AccountCleanupRequestedListenerTest {

    private static final Fixture REQUESTED = ContractFixtures.load("account-cleanup.requested/requested");

    private static final String ENV = "test.";
    private static final UUID SAGA = UUID.fromString("01a0f2d5-0000-7000-8000-000000000d01");
    private static final UUID USER = UUID.fromString("01a0f2d4-6180-7000-8000-446655440000");

    @Mock
    private CleanUpAccountUsecase usecase;

    private AccountCleanupRequestedListener listener;

    @BeforeEach
    void setUp() {
        listener = new AccountCleanupRequestedListener(
                new AccountCleanupRequestedMessageMapper(JsonMapper.builder().build()), usecase);
    }

    @Test
    @DisplayName("계약 픽스처의 정리 요청을 Command로 옮겨 usecase를 부른다")
    void handlesRequest() {
        // when
        listener.onMessage(REQUESTED.record(ENV));

        // then
        verify(usecase).handle(new CleanUpAccountCommand(ENV + REQUESTED.topic(), REQUESTED.eventId(), SAGA, USER,
                REQUESTED.valueJson()));
    }

    @Test
    @DisplayName("헤더 id가 없으면 건너뛴다 — 예외로 올리지 않는다")
    void skipsMissingEventId() {
        // when
        listener.onMessage(REQUESTED.record(ENV, REQUESTED.key(), REQUESTED.valueJson(), null));

        // then
        verifyNoInteractions(usecase);
    }

    @Test
    @DisplayName("본문의 사용자와 Kafka key가 다르면 건너뛴다")
    void skipsKeyMismatch() {
        // when
        listener.onMessage(REQUESTED.record(ENV, "01a1ee0f-4fee-7d58-a7b2-925ef4d37f36", REQUESTED.valueJson(),
                REQUESTED.eventId()));

        // then
        verifyNoInteractions(usecase);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-json",
            "null",
            "{\"schema_version\":2,\"event_type\":\"ACCOUNT_CLEANUP_REQUESTED\","
                    + "\"saga_id\":\"01a0f2d5-0000-7000-8000-000000000d01\","
                    + "\"user_id\":\"01a0f2d4-6180-7000-8000-446655440000\"}",
            "{\"schema_version\":1,\"event_type\":\"USER_CHANGED\","
                    + "\"saga_id\":\"01a0f2d5-0000-7000-8000-000000000d01\","
                    + "\"user_id\":\"01a0f2d4-6180-7000-8000-446655440000\"}",
            "{\"schema_version\":1,\"event_type\":\"ACCOUNT_CLEANUP_REQUESTED\","
                    + "\"user_id\":\"01a0f2d4-6180-7000-8000-446655440000\"}"
    })
    @DisplayName("본문 형식 · 모르는 버전이나 종류 · saga_id 없음은 건너뛴다")
    void skipsContractViolations(String body) {
        // when
        listener.onMessage(REQUESTED.record(ENV, REQUESTED.key(), body, REQUESTED.eventId()));

        // then
        verifyNoInteractions(usecase);
    }
}
