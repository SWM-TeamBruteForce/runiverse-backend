package com.runiverse.running_session.presentation.running.kafka;

import com.runiverse.running_session.application.running.port.in.ChangePlayerProfileUsecase;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

// 사용자 변경을 받는다 — 계약 위반은 Mapper가 건너뛴다. usecase 예외는 그대로 올린다 —
// 잠깐 생긴 DB 문제는 다시 받고, 나머지는 오류 처리기가 위치를 남기고 넘긴다(보관하지 않는다, 14-2)
@Component
@ConditionalOnBooleanProperty("kafka.consumer.enabled")
@RequiredArgsConstructor
public class UserChangedListener {

    private final UserChangedMessageMapper userChangedMessageMapper;
    private final ChangePlayerProfileUsecase changePlayerProfileUsecase;

    @KafkaListener(topics = "${kafka.env}.user.changed",
            groupId = "${kafka.env}.running-session-service.user-changed")
    public void onMessage(ConsumerRecord<String, String> record) {
        userChangedMessageMapper.toCommand(record).ifPresent(changePlayerProfileUsecase::handle);
    }
}
