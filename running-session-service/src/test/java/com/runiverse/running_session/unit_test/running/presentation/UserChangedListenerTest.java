package com.runiverse.running_session.unit_test.running.presentation;

import com.runiverse.running_session.application.running.command.changeprofile.ChangePlayerProfileCommand;
import com.runiverse.running_session.application.running.port.in.ChangePlayerProfileUsecase;
import com.runiverse.running_session.presentation.running.kafka.UserChangedListener;
import com.runiverse.running_session.presentation.running.kafka.UserChangedMessageMapper;
import com.runiverse.running_session.support.ContractFixtures;
import com.runiverse.running_session.support.ContractFixtures.Fixture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.UUID;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("사용자 변경 이벤트 리스너 단위 테스트")
class UserChangedListenerTest {

    private static final Fixture CHANGED = ContractFixtures.load("user.changed/changed");
    private static final Fixture DELETED = ContractFixtures.load("user.changed/deleted");

    private static final String ENV = "test.";
    private static final UUID USER_ID = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");
    private static final String PROFILE_IMAGE_KEY =
            "profiles/01a0f2d4-6180-7000-8000-446655440015/01a0f2d5-2b3c-7000-8000-000000000a02.jpg";

    @Mock
    private ChangePlayerProfileUsecase usecase;

    private UserChangedListener listener;

    @BeforeEach
    void setUp() {
        listener = new UserChangedListener(new UserChangedMessageMapper(JsonMapper.builder().build()), usecase);
    }

    @Test
    @DisplayName("계약 픽스처의 프로필 변경을 Command로 옮겨 usecase를 부른다")
    void handlesProfileChange() {
        // when
        listener.onMessage(CHANGED.record(ENV));

        // then
        verify(usecase).handle(new ChangePlayerProfileCommand(ENV + CHANGED.topic(), CHANGED.eventId(), USER_ID,
                false, "새닉네임", PROFILE_IMAGE_KEY, CHANGED.valueJson()));
    }

    @Test
    @DisplayName("사진이 null이면 null로 넘긴다")
    void handlesMissingImage() {
        // given
        ObjectNode body = CHANGED.valueCopy();
        ((ObjectNode) body.get("profile")).putNull("profile_image_key");
        String json = ContractFixtures.json(body);

        // when
        listener.onMessage(CHANGED.record(ENV, CHANGED.key(), json, CHANGED.eventId()));

        // then
        verify(usecase).handle(new ChangePlayerProfileCommand(ENV + CHANGED.topic(), CHANGED.eventId(), USER_ID,
                false, "새닉네임", null, json));
    }

    @Test
    @DisplayName("계약 픽스처의 탈퇴 끝은 프로필 없이 넘긴다 — 보내는 쪽은 탈퇴 saga 때 생긴다")
    void handlesDeletion() {
        // when
        listener.onMessage(DELETED.record(ENV));

        // then
        verify(usecase).handle(new ChangePlayerProfileCommand(ENV + DELETED.topic(), DELETED.eventId(), USER_ID,
                true, null, null, DELETED.valueJson()));
    }

    @Test
    @DisplayName("헤더 id가 없으면 건너뛴다 — 예외로 올리지 않는다")
    void skipsMissingEventId() {
        // when
        listener.onMessage(CHANGED.record(ENV, CHANGED.key(), CHANGED.valueJson(), null));

        // then
        verifyNoInteractions(usecase);
    }

    @Test
    @DisplayName("본문의 사용자와 Kafka key가 다르면 건너뛴다")
    void skipsKeyMismatch() {
        // when
        listener.onMessage(CHANGED.record(ENV, "01a1ee0f-4fee-7d58-a7b2-925ef4d37f36", CHANGED.valueJson(),
                CHANGED.eventId()));

        // then
        verifyNoInteractions(usecase);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-json",
            "null",
            "{\"schema_version\":2,\"event_type\":\"USER_CHANGED\","
                    + "\"user_id\":\"01a0f2d4-6180-7000-8000-446655440015\",\"deleted\":true}",
            "{\"schema_version\":1,\"event_type\":\"USER_CHANGED\","
                    + "\"user_id\":\"01a0f2d4-6180-7000-8000-446655440015\"}",
            "{\"schema_version\":1,\"event_type\":\"USER_CHANGED\","
                    + "\"user_id\":\"01a0f2d4-6180-7000-8000-446655440015\",\"deleted\":false,\"profile\":null}"
    })
    @DisplayName("본문 형식 · 모르는 버전 · deleted 없음 · 탈퇴가 아닌데 프로필 없음은 건너뛴다")
    void skipsContractViolations(String body) {
        // when
        listener.onMessage(CHANGED.record(ENV, CHANGED.key(), body, CHANGED.eventId()));

        // then
        verifyNoInteractions(usecase);
    }
}
