package com.runiverse.running_session.unit_test.infrastructure.persistence.running;

import com.runiverse.running_session.application.running.port.out.CreatedRunningRecord;
import com.runiverse.running_session.domain.running.record.RunningRecord;
import com.runiverse.running_session.domain.running.record.RunningRecord.SegmentDraft;
import com.runiverse.running_session.domain.running.record.RunningRecord.SplitDraft;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.infrastructure.persistence.running.RunningRecordJpaEntity;
import com.runiverse.running_session.infrastructure.persistence.running.RunningRecordPersistenceAdapter;
import com.runiverse.running_session.infrastructure.persistence.running.RunningRoomJpaEntity;
import com.runiverse.running_session.infrastructure.persistence.running.RunningSegmentJpaEntity;
import com.runiverse.running_session.infrastructure.persistence.running.RunningSplitJpaEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 기록 저장 어댑터 단위 테스트")
class RunningRecordPersistenceAdapterTest {

    private static final long ROOM_ID = 125L;
    private static final UUID USER_ID = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 8, 20, 0);

    @Mock
    private EntityManager entityManager;

    private RunningRecordPersistenceAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new RunningRecordPersistenceAdapter(entityManager);
    }

    // 조각 2개, 구간 splitCount개 — 1번 조각에 첫 구간 하나, 나머지는 2번 조각에 이어 붙는다.
    // 끊긴 곳에 걸친 2번 구간은 2번 조각의 0번 점 하나([0, 0])이고, 그 뒤는 [0, 1] · [1, 2] …로 이어진다
    private static RunningRecord record(int splitCount) {
        List<SplitDraft> splits = new ArrayList<>();
        splits.add(SplitDraft.create(1, 1, 330, 10, 3, 0, 1,
                START, START.plusSeconds(3), 1, null, null));
        for (int number = 2; number <= splitCount; number++) {
            int start = Math.max(0, number - 3);
            int end = number == 2 ? 0 : number - 2;
            LocalDateTime startAt = START.plusSeconds(3L * (number - 1));
            splits.add(SplitDraft.create(number, 2, 330, 10, 3, start, end,
                    startAt, startAt.plusSeconds(3), 1, 170, -1));
        }
        return RunningRecord.finish()
                .runningRoomId(ROOM_ID)
                .userId(USER_ID)
                .avgPace(330)
                .totalDistance(10 * splitCount)
                .totalDuration(3 * splitCount)
                .totalCalories(splitCount)
                .avgCadence(170)
                .totalElevationGain(4)
                .gpsTrackKey("gps-tracks/2026/12/08/125-abc.json")
                .segments(List.of(new SegmentDraft(1, "a~l~Fjk~uOwHJy@P"), new SegmentDraft(2, "c~l~Fjk~uOwHJ")))
                .startAt(START)
                .endAt(START.plusSeconds(3L * splitCount))
                .weatherCode(61)
                .temperature(new BigDecimal("3.5"))
                .splits(splits)
                .build();
    }

    // IDENTITY라 persist가 곧 INSERT이고 ID가 채워진다 — 목에서는 persist 때 직접 넣어 흉내 낸다
    private void assignIdsOnPersist() {
        long[] next = {1_000_000L};
        willAnswer(invocation -> {
            Object entity = invocation.getArgument(0);
            if (entity instanceof RunningRecordJpaEntity) {
                ReflectionTestUtils.setField(entity, "runningRecordId", next[0]++);
            } else if (entity instanceof RunningSegmentJpaEntity) {
                ReflectionTestUtils.setField(entity, "runningSegmentId", next[0]++);
            }
            return null;
        }).given(entityManager).persist(any());
    }

    @Nested
    @DisplayName("기록 만들기")
    class Create {

        @Test
        @DisplayName("기록 → 조각 → 구간 순으로 넣고 값을 그대로 옮긴다")
        void persistsRecordSegmentsAndSplitsInOrder() {
            // given
            RunningRoomJpaEntity room = mock(RunningRoomJpaEntity.class);
            given(entityManager.getReference(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(room);
            given(entityManager.getReference(eq(RunningSegmentJpaEntity.class), any()))
                    .willAnswer(invocation -> mock(RunningSegmentJpaEntity.class));
            assignIdsOnPersist();

            // when
            adapter.create(record(3));

            // then -> 조각이 기록 ID를, 구간이 조각 ID를 참조하므로 순서가 바뀌면 FK가 비어 들어간다
            ArgumentCaptor<Object> persisted = ArgumentCaptor.forClass(Object.class);
            verify(entityManager, times(6)).persist(persisted.capture());
            List<Object> entities = persisted.getAllValues();
            assertThat(entities.get(0)).isInstanceOf(RunningRecordJpaEntity.class);
            assertThat(entities.subList(1, 3)).allMatch(RunningSegmentJpaEntity.class::isInstance);
            assertThat(entities.subList(3, 6)).allMatch(RunningSplitJpaEntity.class::isInstance);

            RunningRecordJpaEntity record = (RunningRecordJpaEntity) entities.get(0);
            assertThat(record.getRoom()).isSameAs(room);
            assertThat(record.getUserId()).isEqualTo(USER_ID);
            assertThat(record.getTotalDistance()).isEqualTo(30);
            assertThat(record.getAvgCadence()).isEqualTo(170);
            assertThat(record.getTotalElevationGain()).isEqualTo(4);
            assertThat(record.getWeatherCode()).isEqualTo(61);
            assertThat(record.getTemperature()).isEqualByComparingTo("3.5");

            RunningSegmentJpaEntity secondSegment = (RunningSegmentJpaEntity) entities.get(2);
            assertThat(secondSegment.getRecord()).isSameAs(record);
            assertThat(secondSegment.getSegmentNumber()).isEqualTo(2);
            assertThat(secondSegment.getRoutePolyline()).isEqualTo("c~l~Fjk~uOwHJ");

            RunningSplitJpaEntity firstSplit = (RunningSplitJpaEntity) entities.get(3);
            assertThat(firstSplit.getAvgCadence()).isNull();
            assertThat(firstSplit.getElevationChange()).isNull();
            RunningSplitJpaEntity lastSplit = (RunningSplitJpaEntity) entities.get(5);
            assertThat(lastSplit.getSplitNumber()).isEqualTo(3);
            assertThat(lastSplit.getAvgCadence()).isEqualTo(170);
            assertThat(lastSplit.getElevationChange()).isEqualTo(-1);
        }

        @Test
        @DisplayName("구간은 조각 번호에 맞는 조각 ID를 참조한다")
        void splitReferencesSegmentOfItsNumber() {
            // given
            given(entityManager.getReference(RunningRoomJpaEntity.class, ROOM_ID))
                    .willReturn(mock(RunningRoomJpaEntity.class));
            given(entityManager.getReference(eq(RunningSegmentJpaEntity.class), any()))
                    .willAnswer(invocation -> mock(RunningSegmentJpaEntity.class));
            assignIdsOnPersist();

            // when
            adapter.create(record(3));

            // then -> 기록이 1,000,000, 조각이 1,000,001 · 1,000,002 — 1번 구간은 1번 조각, 나머지는 2번 조각
            InOrder order = inOrder(entityManager);
            order.verify(entityManager).getReference(RunningSegmentJpaEntity.class, 1_000_001L);
            order.verify(entityManager, times(2)).getReference(RunningSegmentJpaEntity.class, 1_000_002L);
        }

        @Test
        @DisplayName("매겨진 기록 번호와 조각 순번별 번호를 돌려준다 — 참가자 결과가 그대로 싣는다")
        void returnsAssignedIds() {
            // given
            given(entityManager.getReference(RunningRoomJpaEntity.class, ROOM_ID))
                    .willReturn(mock(RunningRoomJpaEntity.class));
            given(entityManager.getReference(eq(RunningSegmentJpaEntity.class), any()))
                    .willAnswer(invocation -> mock(RunningSegmentJpaEntity.class));
            assignIdsOnPersist();

            // when
            CreatedRunningRecord created = adapter.create(record(3));

            // then
            assertThat(created).isEqualTo(new CreatedRunningRecord(1_000_000L, Map.of(1, 1_000_001L, 2, 1_000_002L)));
        }

        @Test
        @DisplayName("구간 100개마다 flush · clear해 컨텍스트를 비운다")
        void flushesEveryHundredSplits() {
            // given
            given(entityManager.getReference(RunningRoomJpaEntity.class, ROOM_ID))
                    .willReturn(mock(RunningRoomJpaEntity.class));
            given(entityManager.getReference(eq(RunningSegmentJpaEntity.class), any()))
                    .willAnswer(invocation -> mock(RunningSegmentJpaEntity.class));
            assignIdsOnPersist();

            // when
            adapter.create(record(250));

            // then -> hibernate.jdbc.batch_size(100)와 맞아야 묶여 나간다. 남은 50개는 커밋 flush가 넣는다
            verify(entityManager, times(2)).flush();
            verify(entityManager, times(2)).clear();
        }

        @Test
        @DisplayName("이미 저장된 기록은 다시 넣지 않는다")
        void rejectsRestoredRecord() {
            // given
            RunningRecord restored = RunningRecord.restore(1_000_000L)
                    .runningRoomId(ROOM_ID)
                    .userId(USER_ID)
                    .avgPace(330)
                    .totalDistance(10)
                    .totalDuration(3)
                    .totalCalories(1)
                    .gpsTrackKey("gps-tracks/2026/12/08/125-abc.json")
                    .segments(List.of(new SegmentDraft(1, "a~l~Fjk~uO")))
                    .startAt(START)
                    .endAt(START.plusSeconds(3))
                    .weatherCode(0)
                    .temperature(new BigDecimal("15.0"))
                    .splits(List.of(SplitDraft.create(1, 1, 330, 10, 3, 0, 1,
                            START, START.plusSeconds(3), 1, null, null)))
                    .build();

            // when & then -> 기록은 write-once다 — 멱등 종료가 같은 기록을 두 번 넣으면 안 된다
            assertThatThrownBy(() -> adapter.create(restored)).isInstanceOf(IllegalStateException.class);
            verify(entityManager, never()).persist(any());
        }
    }

    @Nested
    @DisplayName("방에 기록이 있는지")
    class ExistsInRoom {

        @Mock
        private TypedQuery<Long> query;

        @Test
        @DisplayName("하나라도 있으면 true, 없으면 false")
        void countsRecordsOfRoom() {
            // given
            given(entityManager.createQuery(anyString(), eq(Long.class))).willReturn(query);
            given(query.setParameter("roomId", ROOM_ID)).willReturn(query);
            given(query.getSingleResult()).willReturn(1L, 0L);

            // when & then -> 방을 FINISHED로 닫을지 CANCELLED로 닫을지 가른다
            assertThat(adapter.existsInRoom(new RunningRoomId(ROOM_ID))).isTrue();
            assertThat(adapter.existsInRoom(new RunningRoomId(ROOM_ID))).isFalse();
        }
    }
}
