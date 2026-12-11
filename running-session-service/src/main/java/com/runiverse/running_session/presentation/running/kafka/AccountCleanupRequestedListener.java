package com.runiverse.running_session.presentation.running.kafka;

import com.runiverse.running_session.application.running.port.in.CleanUpAccountUsecase;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

// 탈퇴 정리 요청(14-5)을 받는다 — 계약 위반은 Mapper가 건너뛴다. usecase 예외는 그대로 올린다 —
// 오류 처리기가 위치를 남기고 넘긴다(보관하지 않는다). 빠진 정리는 메인이 같은 saga로 다시 보낸다(D-89)
@Component
@ConditionalOnBooleanProperty("kafka.consumer.enabled")
@RequiredArgsConstructor
public class AccountCleanupRequestedListener {

    private final AccountCleanupRequestedMessageMapper accountCleanupRequestedMessageMapper;
    private final CleanUpAccountUsecase cleanUpAccountUsecase;

    @KafkaListener(topics = "${kafka.env}.account-cleanup.requested",
            groupId = "${kafka.env}.running-session-service.account-cleanup")
    public void onMessage(ConsumerRecord<String, String> record) {
        accountCleanupRequestedMessageMapper.toCommand(record).ifPresent(cleanUpAccountUsecase::handle);
    }
}
