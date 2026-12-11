package com.runiverse.running_service.presentation.running.kafka;

import com.runiverse.running_service.application.running.port.in.ApplyParticipantResultUsecase;
import com.runiverse.running_service.application.running.port.in.ApplyRoomCombosUsecase;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

// 러닝 결과를 받는다 — 참가자 결과(14-3)와 방 콤보(14-4)가 같은 토픽 · 같은 방 키로 와서 event_type으로 가른다.
// 검사 · Command 변환은 RunningRoomResultMessageMapper가 한다. 예외는 모두 그대로 올린다 — 오류 처리기(KafkaConsumerConfig)가
// 잠깐 생긴 DB · Redis 문제는 다시 받고, 나머지는 보관 표(inbox_archived_events)에 남기고 넘긴다.
// 구독(kafka.consumer.enabled)과 이 리스너 설정(kafka.consumer.running-result.enabled)이 둘 다 켜져야 만든다 —
// 토픽 · 권한이 없는 환경에서 켜면 기동하지 않아(missing-topics-fatal) 켜는 순서를 따로 지킨다(D-110 2)
@Component
@ConditionalOnBooleanProperty(name = {"kafka.consumer.enabled", "kafka.consumer.running-result.enabled"})
@RequiredArgsConstructor
public class RunningRoomResultListener {

    private final RunningRoomResultMessageMapper runningRoomResultMessageMapper;
    private final ApplyParticipantResultUsecase applyParticipantResultUsecase;
    private final ApplyRoomCombosUsecase applyRoomCombosUsecase;

    // 인스턴스가 여럿이어도 그룹 하나로 받는다 — 같은 방의 결과 · 콤보는 한 파티션이라 보낸 차례대로 반영된다
    @KafkaListener(topics = "${kafka.env}.running-room.result",
            groupId = "${kafka.env}.running-service.running-room-result")
    public void onMessage(ConsumerRecord<String, String> record) {
        switch (runningRoomResultMessageMapper.read(record)) {
            case ParticipantResultMessage message ->
                    applyParticipantResultUsecase.handle(runningRoomResultMessageMapper.toCommand(record, message));
            case RoomCombosMessage message ->
                    applyRoomCombosUsecase.handle(runningRoomResultMessageMapper.toCommand(record, message));
        }
    }
}
