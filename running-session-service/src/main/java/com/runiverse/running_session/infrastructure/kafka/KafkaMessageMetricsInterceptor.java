package com.runiverse.running_session.infrastructure.kafka;

import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.listener.RecordInterceptor;

// 리스너가 예외 없이 끝낸 메시지를 성공으로 센다 — inbox가 거른 중복도 정상 처리라 여기에 든다.
// 실패는 다시 받을지 넘길지가 정해진 뒤 오류 처리기가 센다(KafkaConsumerConfig)
@RequiredArgsConstructor
public class KafkaMessageMetricsInterceptor implements RecordInterceptor<Object, Object> {

    private final KafkaMessageMeter kafkaMessageMeter;

    @Override
    public ConsumerRecord<Object, Object> intercept(ConsumerRecord<Object, Object> record,
                                                    Consumer<Object, Object> consumer) {
        return record;
    }

    @Override
    public void success(ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
        kafkaMessageMeter.success(record.topic());
    }
}
