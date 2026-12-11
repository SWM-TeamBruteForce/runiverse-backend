package com.runiverse.running_session.presentation.running.kafka;

import com.runiverse.running_session.application.running.port.in.ConfirmRunningRoomUsecase;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

// 방 확정을 받는다 — 검사 · Command 변환은 RoomConfirmedMessageMapper가 한다.
// 예외는 모두 그대로 올린다 — 오류 처리기(KafkaConsumerConfig)가 잠깐 생긴 DB 문제는 다시 받고, 나머지는 보관 표에 남기고 넘긴다.
// 로컬은 브로커에 닿지 않아 kafka.consumer.enabled=false로 이 빈을 만들지 않는다(E2E는 compose의 평문 브로커로 켠다)
@Component
@ConditionalOnBooleanProperty("kafka.consumer.enabled")
@RequiredArgsConstructor
public class RoomConfirmedListener {

    private final RoomConfirmedMessageMapper roomConfirmedMessageMapper;
    private final ConfirmRunningRoomUsecase confirmRunningRoomUsecase;

    // 인스턴스가 여럿이어도 그룹 하나로 받는다 — 이벤트 하나는 한 인스턴스만 처리한다
    @KafkaListener(topics = "${kafka.env}.running-room.confirmed",
            groupId = "${kafka.env}.running-session-service.room-confirmed")
    public void onMessage(ConsumerRecord<String, String> record) {
        confirmRunningRoomUsecase.handle(roomConfirmedMessageMapper.toCommand(record));
    }
}
