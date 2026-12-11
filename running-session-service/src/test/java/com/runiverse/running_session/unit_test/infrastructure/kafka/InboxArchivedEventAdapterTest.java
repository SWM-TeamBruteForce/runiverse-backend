package com.runiverse.running_session.unit_test.infrastructure.kafka;

import com.runiverse.running_session.domain.running.room.exception.UnsupportedRunningRoomTypeException;
import com.runiverse.running_session.infrastructure.kafka.inbox.InboxArchivedEventAdapter;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("처리 못 한 이벤트 보관 어댑터 단위 테스트")
class InboxArchivedEventAdapterTest {

    @Mock
    private EntityManager entityManager;
    @Mock
    private Query query;

    private InboxArchivedEventAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new InboxArchivedEventAdapter(entityManager);
        given(entityManager.createNativeQuery(anyString())).willReturn(query);
        given(query.setParameter(anyString(), any())).willReturn(query);
    }

    @Test
    @DisplayName("메시지 위치를 PK로 ON CONFLICT DO NOTHING을 하고 받은 그대로와 원인을 남긴다")
    void archivesByPosition() {
        // given
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>("test.running-room.confirmed", 1, 7L, "125", "not-json");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

        // when
        adapter.archive(record, new UnsupportedRunningRoomTypeException());

        // then
        verify(entityManager).createNativeQuery(sql.capture());
        assertThat(sql.getValue()).contains("ON CONFLICT (topic, kafka_partition, kafka_offset) DO NOTHING");
        verify(query).setParameter("topic", "test.running-room.confirmed");
        verify(query).setParameter("partition", 1);
        verify(query).setParameter("offset", 7L);
        verify(query).setParameter("messageKey", "125");
        verify(query).setParameter("payload", "not-json");
        verify(query).setParameter(eq("error"), startsWith(UnsupportedRunningRoomTypeException.class.getName()));
        verify(query).executeUpdate();
    }

    @Test
    @DisplayName("key가 칼럼 길이(64)를 넘으면 잘라 넣는다 — 보관이 실패해 계속 다시 받지 않게")
    void truncatesLongKey() {
        // given
        ConsumerRecord<String, String> record =
                new ConsumerRecord<>("test.running-room.confirmed", 0, 1L, "k".repeat(100), null);

        // when
        adapter.archive(record, new NullPointerException());

        // then
        verify(query).setParameter("messageKey", "k".repeat(64));
    }
}
