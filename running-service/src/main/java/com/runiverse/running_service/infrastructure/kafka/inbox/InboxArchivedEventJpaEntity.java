package com.runiverse.running_service.infrastructure.kafka.inbox;

import com.runiverse.running_service.infrastructure.persistence.common.BaseCreatedAtEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;

// 처리하지 못하고 넘긴 러닝 결과 · 방 콤보 — 넘기면 메인 사본에 그 결과가 없어 사람이 보고 다시 넣어야 한다.
// 토픽 보관(7일)이 끝나도 남게 DB에 둔다. 음악 완료는 여기 쓰지 않고 로그만 남긴다.
// 받은 그대로를 남긴다(본문이 JSON이 아닐 수도 있어 text). 쓰기는 InboxArchivedEventAdapter의 INSERT … ON CONFLICT DO NOTHING이다
@Getter
@Entity
@Table(name = "inbox_archived_events")
@IdClass(InboxArchivedEventJpaEntity.Pk.class)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InboxArchivedEventJpaEntity extends BaseCreatedAtEntity {

    // 메시지 위치 — 헤더 id가 없는 메시지도 남겨야 해서 이벤트 키가 아니라 위치로 가른다
    @Id
    @Column(name = "topic", nullable = false, updatable = false, length = 100)
    private String topic;
    // partition · offset은 SQL 예약어라 이름 앞에 kafka_를 붙인다
    @Id
    @Column(name = "kafka_partition", nullable = false, updatable = false)
    private int kafkaPartition;
    @Id
    @Column(name = "kafka_offset", nullable = false, updatable = false)
    private long kafkaOffset;

    @Column(name = "message_key", updatable = false, length = 64)
    private String messageKey;
    // 결과 한 건이 1 MB를 넘을 수 있다(api-spec 14-3 「크기」)
    @Column(name = "payload", updatable = false, columnDefinition = "text")
    private String payload;
    // 넘긴 까닭 — 예외 종류와 메시지
    @Column(name = "error", nullable = false, updatable = false, columnDefinition = "text")
    private String error;

    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Pk implements Serializable {

        private String topic;
        private int kafkaPartition;
        private long kafkaOffset;
    }
}
