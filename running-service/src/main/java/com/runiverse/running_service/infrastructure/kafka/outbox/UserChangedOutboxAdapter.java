package com.runiverse.running_service.infrastructure.kafka.outbox;

import com.runiverse.running_service.application.user.port.out.PublishUserChangedPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.infrastructure.kafka.outbox.OutboxEventJpaEntity.AggregateType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

// 사용자 변경을 아웃박스에 쓴다 — 본문은 api-spec 14-2(snake_case), 세션과 맞춘 계약이라 이름을 바꾸지 않는다.
// key는 user_id라 같은 사용자의 변경은 같은 파티션으로 가 순서가 지켜진다
@Component
@RequiredArgsConstructor
public class UserChangedOutboxAdapter implements PublishUserChangedPort {

    static final String TOPIC = "user.changed";
    private static final int SCHEMA_VERSION = 1;
    private static final String EVENT_TYPE = "USER_CHANGED";

    private final OutboxEventWriter outboxEventWriter;

    @Override
    public void publishChanged(UserId userId, String nickname, String profileImageKey) {
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("nickname", nickname);
        profile.put("profile_image_key", profileImageKey);   // 사진이 없으면 null — 키는 빼지 않는다

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schema_version", SCHEMA_VERSION);
        payload.put("event_type", EVENT_TYPE);
        payload.put("user_id", userId.value().toString());
        payload.put("deleted", false);
        payload.put("profile", profile);
        // 로그용이다 — 받는 쪽은 순서 판단에 쓰지 않는다
        payload.put("changed_at", OutboxEventWriter.offsetTime(LocalDateTime.now()));
        outboxEventWriter.write(AggregateType.USER, userId.value().toString(), TOPIC, payload);
    }

    // 탈퇴 끝 — 프로필은 null로 싣는다(키는 빼지 않는다, 14-2)
    @Override
    public void publishDeleted(UserId userId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schema_version", SCHEMA_VERSION);
        payload.put("event_type", EVENT_TYPE);
        payload.put("user_id", userId.value().toString());
        payload.put("deleted", true);
        payload.put("profile", null);
        payload.put("changed_at", OutboxEventWriter.offsetTime(LocalDateTime.now()));
        outboxEventWriter.write(AggregateType.USER, userId.value().toString(), TOPIC, payload);
    }
}
