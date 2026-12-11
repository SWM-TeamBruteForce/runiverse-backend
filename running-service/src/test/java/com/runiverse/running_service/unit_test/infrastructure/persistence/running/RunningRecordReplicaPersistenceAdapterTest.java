package com.runiverse.running_service.unit_test.infrastructure.persistence.running;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.application.running.port.out.RunningRecordOwner;
import com.runiverse.running_service.application.running.port.out.RunningRecordReplica;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.infrastructure.persistence.running.RunningRecordReplicaPersistenceAdapter;
import com.runiverse.running_service.infrastructure.persistence.running.RunningSegmentJpaEntity;
import com.runiverse.running_service.infrastructure.persistence.running.RunningSplitJpaEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;
import jakarta.persistence.TypedQuery;
import org.hibernate.query.TypedParameterValue;
import org.hibernate.type.StandardBasicTypes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

// 네이티브 INSERT의 문장 · 값만 본다. 실제 SQL(충돌 무시 · null 타입 · IDENTITY에 번호 넣기)은 E2E가 돌린다(D-110 6)
@ExtendWith(MockitoExtension.class)
@DisplayName("기록 사본 어댑터 단위 테스트")
class RunningRecordReplicaPersistenceAdapterTest {

    private static final long RECORD_ID = 1_000_001L;
    private static final long SEGMENT_ID = 1_000_003L;
    private static final LocalDateTime FINALIZED_AT = LocalDateTime.of(2026, 12, 1, 21, 42, 10);
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 1, 21, 0, 3);

    @Mock
    private EntityManager entityManager;
    @Mock
    private Query query;

    @InjectMocks
    private RunningRecordReplicaPersistenceAdapter adapter;

    private UUID userId;

    @BeforeEach
    void setUp() {
        userId = UuidCreator.getTimeOrderedEpoch();
    }

    @Nested
    @DisplayName("기록 넣기")
    class InsertRecord {

        @BeforeEach
        void setUp() {
            given(entityManager.createNativeQuery(anyString())).willReturn(query);
            given(query.setParameter(anyString(), any())).willReturn(query);
        }

        @Test
        @DisplayName("받은 번호로 ON CONFLICT (번호) DO NOTHING이고 created_at은 확정 시각이다")
        void insertsWithReceivedIdAndFinalizedAt() {
            // given
            given(query.executeUpdate()).willReturn(1);
            ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

            // when
            boolean inserted = adapter.insertRecordIfAbsent(record(168, 22, List.of()));

            // then
            assertThat(inserted).isTrue();
            verify(entityManager).createNativeQuery(sql.capture());
            assertThat(sql.getValue()).contains("ON CONFLICT (running_record_id) DO NOTHING");
            verify(query).setParameter("recordId", RECORD_ID);
            verify(query).setParameter("roomId", 125L);
            verify(query).setParameter("userId", userId);
            verify(query).setParameter("temperature", new BigDecimal("15.0"));
            verify(query).setParameter("createdAt", FINALIZED_AT);
            verify(query).setParameter("startAt", START_AT);
        }

        @Test
        @DisplayName("같은 번호가 있어 0행이면 false다 — 예외가 아니다")
        void returnsFalseOnConflict() {
            // given
            given(query.executeUpdate()).willReturn(0);

            // when
            boolean inserted = adapter.insertRecordIfAbsent(record(168, 22, List.of()));

            // then
            assertThat(inserted).isFalse();
        }

        @Test
        @DisplayName("케이던스 · 고도가 없으면 integer 타입을 붙인 null로 묶는다 — 타입 없는 null은 bytea가 된다")
        void bindsTypedNulls() {
            // given
            given(query.executeUpdate()).willReturn(1);

            // when
            adapter.insertRecordIfAbsent(record(null, null, List.of()));

            // then
            verify(query).setParameter(eq("avgCadence"), argThat(value -> value instanceof TypedParameterValue<?> typed
                    && typed.value() == null && typed.type() == StandardBasicTypes.INTEGER));
            verify(query).setParameter(eq("totalElevationGain"), argThat(value ->
                    value instanceof TypedParameterValue<?> typed && typed.value() == null));
        }

        @Test
        @DisplayName("조각은 한 문장씩 받은 번호로 넣고 created_at은 확정 시각이다")
        void insertsSegmentsWithReceivedIds() {
            // given
            ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
            RunningRecordReplica record = record(168, 22, List.of());

            // when
            adapter.insertSegmentsIfAbsent(record);

            // then
            verify(entityManager, times(2)).createNativeQuery(sql.capture());
            assertThat(sql.getValue()).contains("ON CONFLICT (running_segment_id) DO NOTHING");
            verify(query).setParameter("segmentId", SEGMENT_ID);
            verify(query).setParameter("segmentId", SEGMENT_ID + 1);
            verify(query, times(2)).setParameter("recordId", RECORD_ID);
            verify(query, times(2)).setParameter("createdAt", FINALIZED_AT);
            verify(query, times(2)).executeUpdate();
        }
    }

    @Nested
    @DisplayName("주인 조회")
    class LoadOwners {

        @Mock
        private TypedQuery<Tuple> tupleQuery;

        @BeforeEach
        void setUp() {
            given(entityManager.createQuery(anyString(), eq(Tuple.class))).willReturn(tupleQuery);
            given(tupleQuery.setParameter(anyString(), any())).willReturn(tupleQuery);
        }

        @Test
        @DisplayName("기록 번호의 (방, 사용자)를 돌려준다")
        void loadsRecordOwner() {
            // given
            Tuple row = mock(Tuple.class);
            given(row.get("roomId", Long.class)).willReturn(125L);
            given(row.get("userId", UUID.class)).willReturn(userId);
            given(tupleQuery.getResultStream()).willReturn(Stream.of(row));

            // when
            Optional<RunningRecordOwner> owner = adapter.loadRecordOwner(RECORD_ID);

            // then
            assertThat(owner).contains(new RunningRecordOwner(new RunningRoomId(125L), new UserId(userId)));
            verify(tupleQuery).setParameter("recordId", RECORD_ID);
        }

        @Test
        @DisplayName("조각 번호마다 그 조각의 기록 번호를 돌려준다")
        void loadsSegmentRecordIds() {
            // given
            Tuple row = mock(Tuple.class);
            given(row.get("segmentId", Long.class)).willReturn(SEGMENT_ID);
            given(row.get("recordId", Long.class)).willReturn(RECORD_ID);
            given(tupleQuery.getResultStream()).willReturn(Stream.of(row));

            // when
            Map<Long, Long> owners = adapter.loadSegmentRecordIds(List.of(SEGMENT_ID, SEGMENT_ID + 1));

            // then — 없는 번호는 결과에 없다
            assertThat(owners).containsExactly(Map.entry(SEGMENT_ID, RECORD_ID));
            verify(tupleQuery).setParameter("segmentIds", List.of(SEGMENT_ID, SEGMENT_ID + 1));
        }
    }

    @Test
    @DisplayName("조각 번호가 비어 있으면 묻지 않는다")
    void skipsEmptySegmentLookup() {
        // when
        Map<Long, Long> owners = adapter.loadSegmentRecordIds(List.of());

        // then
        assertThat(owners).isEmpty();
        verify(entityManager, never()).createQuery(anyString(), eq(Tuple.class));
    }

    @Test
    @DisplayName("구간은 조각 프록시를 가리켜 엔티티로 넣고, 100개마다 flush · clear 한다")
    void persistsSplitsInBatches() {
        // given
        RunningSegmentJpaEntity segment = mock(RunningSegmentJpaEntity.class);
        given(entityManager.getReference(RunningSegmentJpaEntity.class, SEGMENT_ID)).willReturn(segment);
        List<RunningRecordReplica.Split> splits = new ArrayList<>();
        for (int i = 1; i <= 201; i++) {
            splits.add(new RunningRecordReplica.Split(SEGMENT_ID, i, 10, 4, 400, null, null, 1,
                    i - 1, i, START_AT.plusSeconds(4L * (i - 1)), START_AT.plusSeconds(4L * i)));
        }

        // when
        adapter.insertSplits(record(168, 22, splits));

        // then
        ArgumentCaptor<RunningSplitJpaEntity> persisted = ArgumentCaptor.forClass(RunningSplitJpaEntity.class);
        verify(entityManager, times(201)).persist(persisted.capture());
        assertThat(persisted.getAllValues().getFirst().getSegment()).isSameAs(segment);
        assertThat(persisted.getAllValues().getFirst().getSplitNumber()).isEqualTo(1);
        verify(entityManager, times(2)).flush();
        verify(entityManager, times(2)).clear();
    }

    private RunningRecordReplica record(Integer avgCadence, Integer elevationGain,
                                        List<RunningRecordReplica.Split> splits) {
        return new RunningRecordReplica(RECORD_ID, new RunningRoomId(125L), new UserId(userId), FINALIZED_AT,
                START_AT, FINALIZED_AT.minusSeconds(15), 5000, 2512, 502, avgCadence, elevationGain, 310, 61,
                new BigDecimal("15.0"), "gps-tracks/" + userId + "/125/2026-12-01.json",
                List.of(new RunningRecordReplica.Segment(SEGMENT_ID, 1, "_p~iF~ps|U_ulLnnqC"),
                        new RunningRecordReplica.Segment(SEGMENT_ID + 1, 2, "_p~iF~ps|U")),
                splits);
    }
}
