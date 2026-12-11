package com.runiverse.running_service.presentation.user.kafka;

import com.runiverse.running_service.application.user.port.in.CompleteAccountDeletionUsecase;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

// 탈퇴 정리 완료(14-6) 구독 — 결과 구독처럼 전용 설정으로 켠다(D-126). 토픽 · 권한이 없는 환경에서 켜면 뜨지 않는다
@Component
@ConditionalOnBooleanProperty(name = {"kafka.consumer.enabled", "kafka.consumer.account-cleanup.enabled"})
@RequiredArgsConstructor
public class AccountCleanupCompletedListener {

    private final AccountCleanupCompletedMessageMapper accountCleanupCompletedMessageMapper;
    private final CompleteAccountDeletionUsecase completeAccountDeletionUsecase;

    // 인스턴스가 여럿이어도 그룹 하나로 받는다 — 같은 사용자의 완료는 한 파티션이라 보낸 차례대로 처리된다
    @KafkaListener(topics = "${kafka.env}.account-cleanup.completed",
            groupId = "${kafka.env}.running-service.account-cleanup")
    public void onMessage(ConsumerRecord<String, String> record) {
        completeAccountDeletionUsecase.handle(accountCleanupCompletedMessageMapper.toCommand(record));
    }
}
