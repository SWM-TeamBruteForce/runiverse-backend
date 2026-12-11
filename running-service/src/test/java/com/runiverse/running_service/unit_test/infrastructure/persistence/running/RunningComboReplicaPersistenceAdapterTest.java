package com.runiverse.running_service.unit_test.infrastructure.persistence.running;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.running.port.out.RunningComboReplica;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.infrastructure.persistence.running.RunningComboReplicaPersistenceAdapter;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.hibernate.query.TypedParameterValue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

// 네이티브 INSERT의 문장 · 값만 본다. 실제 SQL(시퀀스 · 자연키 충돌 무시)은 E2E가 돌린다(D-110 6)
@ExtendWith(MockitoExtension.class)
@DisplayName("콤보 사본 어댑터 단위 테스트")
class RunningComboReplicaPersistenceAdapterTest {

    private static final RunningRoomId ROOM_ID = new RunningRoomId(125L);
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 1, 21, 5);

    @Mock
    private EntityManager entityManager;
    @Mock
    private Query query;

    @InjectMocks
    private RunningComboReplicaPersistenceAdapter adapter;

    private final UUID first = UuidCreator.getTimeOrderedEpoch();
    private final UUID second = UuidCreator.getTimeOrderedEpoch();

    @Test
    @DisplayName("콤보마다 메인 시퀀스 번호로 넣고 자연키가 있으면 건너뛴다")
    void insertsWithSequenceAndNaturalKey() {
        // given
        given(entityManager.createNativeQuery(anyString())).willReturn(query);
        given(query.setParameter(anyString(), any())).willReturn(query);
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

        // when
        adapter.insertIfAbsent(ROOM_ID, List.of(combo(1, "sehdFok_fWg@{@g@{@"), combo(2, null)));

        // then
        verify(entityManager, times(2)).createNativeQuery(sql.capture());
        assertThat(sql.getValue())
                .contains("nextval('running_combo_seq')")
                .contains("ON CONFLICT (running_room_id, first_user_id, second_user_id, segment_number) DO NOTHING");
        verify(query, times(2)).setParameter("roomId", 125L);
        verify(query, times(2)).setParameter("firstUserId", first);
        verify(query, times(2)).setParameter("secondUserId", second);
        verify(query).setParameter("segmentNumber", 1);
        verify(query).setParameter("segmentNumber", 2);
        verify(query, times(2)).executeUpdate();
    }

    @Test
    @DisplayName("경로가 없으면 text 타입을 붙인 null로 묶는다")
    void bindsTypedNullPolyline() {
        // given
        given(entityManager.createNativeQuery(anyString())).willReturn(query);
        given(query.setParameter(anyString(), any())).willReturn(query);

        // when
        adapter.insertIfAbsent(ROOM_ID, List.of(combo(1, null)));

        // then
        verify(query).setParameter(eq("firstRoutePolyline"), argThat(value ->
                value instanceof TypedParameterValue<?> typed && typed.value() == null));
    }

    @Test
    @DisplayName("콤보가 없으면 아무것도 넣지 않는다")
    void skipsEmpty() {
        // when
        adapter.insertIfAbsent(ROOM_ID, List.of());

        // then
        verify(entityManager, never()).createNativeQuery(anyString());
    }

    private RunningComboReplica combo(int segmentNumber, String polyline) {
        return new RunningComboReplica(new UserId(first), new UserId(second), segmentNumber, 3, polyline, polyline,
                START_AT, START_AT.plusMinutes(6));
    }
}
