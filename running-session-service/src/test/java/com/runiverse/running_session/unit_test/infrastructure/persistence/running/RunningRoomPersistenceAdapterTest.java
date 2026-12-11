package com.runiverse.running_session.unit_test.infrastructure.persistence.running;

import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.PlayerProfile;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.RunningRoom.ConfirmedPlayer;
import com.runiverse.running_session.domain.running.room.vo.Cooldowns;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.infrastructure.persistence.running.RunningPlayerJpaEntity;
import com.runiverse.running_session.infrastructure.persistence.running.RunningRoomJpaEntity;
import com.runiverse.running_session.infrastructure.persistence.running.RunningRoomPersistenceAdapter;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Query;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝방 저장 어댑터 단위 테스트")
class RunningRoomPersistenceAdapterTest {

    private static final long ROOM_ID = 125L;
    private static final UUID USER_A = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UUID USER_B = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f36");
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 2, 20, 0);

    @Mock
    private EntityManager entityManager;

    private RunningRoomPersistenceAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new RunningRoomPersistenceAdapter(entityManager);
    }

    @Nested
    @DisplayName("없을 때만 넣기")
    class SaveIfAbsent {

        @Mock
        private Query query;

        @BeforeEach
        void setUp() {
            given(entityManager.createNativeQuery(anyString())).willReturn(query);
            given(query.setParameter(anyString(), any())).willReturn(query);
        }

        @Test
        @DisplayName("방이 들어가면 참가자를 JOINED로 모두 넣고 true다")
        void insertsRoomAndPlayers() {
            // given
            given(query.executeUpdate()).willReturn(1);
            RunningRoomJpaEntity reference = roomEntity();
            given(entityManager.getReference(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(reference);
            ArgumentCaptor<RunningPlayerJpaEntity> persisted = ArgumentCaptor.forClass(RunningPlayerJpaEntity.class);

            // when
            boolean saved = adapter.saveIfAbsent(confirmedRoom());

            // then
            assertThat(saved).isTrue();
            verify(entityManager, times(2)).persist(persisted.capture());
            assertThat(persisted.getAllValues())
                    .extracting(RunningPlayerJpaEntity::getRunningPlayerId)
                    .containsExactly(301L, 302L);
            assertThat(persisted.getAllValues().getFirst().getRoom()).isSameAs(reference);
            assertThat(persisted.getAllValues().getFirst().getWeightKg()).isEqualByComparingTo("65.5");
        }

        @Test
        @DisplayName("방 번호 PK로 ON CONFLICT DO NOTHING을 하고 확정 값을 그대로 넣는다")
        void insertsWithConflictGuard() {
            // given
            given(query.executeUpdate()).willReturn(0);
            ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);

            // when
            adapter.saveIfAbsent(confirmedRoom());

            // then
            verify(entityManager).createNativeQuery(sql.capture());
            assertThat(sql.getValue()).contains("ON CONFLICT (running_room_id) DO NOTHING");
            verify(query).setParameter("runningRoomId", ROOM_ID);
            verify(query).setParameter("type", "MATCH");
            verify(query).setParameter("status", "MATCHED");
            verify(query).setParameter("startAt", START_AT);
            verify(query).setParameter("forceFinishAt", START_AT.plusHours(6));
            verify(query).setParameter("targetDistance", 5000);
            verify(query).setParameter("currentPlayerCount", 2);
            verify(query).setParameter("maxPlayerCount", 4);
        }

        @Test
        @DisplayName("이미 있는 방이면 참가자를 넣지 않고 false다")
        void keepsExistingRoom() {
            // given
            given(query.executeUpdate()).willReturn(0);

            // when
            boolean saved = adapter.saveIfAbsent(confirmedRoom());

            // then
            assertThat(saved).isFalse();
            verify(entityManager, never()).persist(any());
        }
    }

    @Nested
    @DisplayName("진행 중 참가가 있는 방 읽기")
    class LoadForUpdate {

        @Mock
        private TypedQuery<Long> roomIdQuery;
        @Mock
        private TypedQuery<RunningRoomJpaEntity> roomQuery;
        @Mock
        private TypedQuery<RunningPlayerJpaEntity> playerQuery;

        @BeforeEach
        void setUp() {
            given(entityManager.createQuery(anyString(), eq(Long.class))).willReturn(roomIdQuery);
            given(roomIdQuery.setParameter(anyString(), any())).willReturn(roomIdQuery);
        }

        @Test
        @DisplayName("진행 중 참가가 없으면 방을 잠그지 않고 빈 목록이다")
        void noActivePlayer() {
            // given
            given(roomIdQuery.getResultList()).willReturn(List.of());

            // when
            List<RunningRoom> rooms = adapter.loadForUpdate(new UserId(USER_A));

            // then
            assertThat(rooms).isEmpty();
            verify(entityManager, never()).createQuery(anyString(), eq(RunningRoomJpaEntity.class));
        }

        @Test
        @DisplayName("방을 번호 순으로 잠그고 참가자까지 애그리거트로 되살린다")
        void locksAndRestores() {
            // given
            RunningRoomJpaEntity room = roomEntity();
            given(roomIdQuery.getResultList()).willReturn(List.of(ROOM_ID));
            given(entityManager.createQuery(anyString(), eq(RunningRoomJpaEntity.class))).willReturn(roomQuery);
            given(roomQuery.setParameter(anyString(), any())).willReturn(roomQuery);
            given(roomQuery.setLockMode(any())).willReturn(roomQuery);
            given(roomQuery.getResultList()).willReturn(List.of(room));
            given(entityManager.createQuery(anyString(), eq(RunningPlayerJpaEntity.class))).willReturn(playerQuery);
            given(playerQuery.setParameter(anyString(), any())).willReturn(playerQuery);
            given(playerQuery.getResultStream()).willReturn(Stream.of(
                    RunningPlayerJpaEntity.joined(301L, room, USER_A, "완두콩", null, new BigDecimal("65.5")),
                    RunningPlayerJpaEntity.joined(302L, room, USER_B, "상대", "profile/b.png",
                            new BigDecimal("70.0"))));

            // when
            List<RunningRoom> rooms = adapter.loadForUpdate(new UserId(USER_A));

            // then
            verify(roomQuery).setLockMode(LockModeType.PESSIMISTIC_WRITE);
            verify(entityManager).createQuery(contains("order by r.runningRoomId"), eq(RunningRoomJpaEntity.class));
            assertThat(rooms).hasSize(1);
            RunningRoom restored = rooms.getFirst();
            assertThat(restored.getRunningRoomId().value()).isEqualTo(ROOM_ID);
            assertThat(restored.getPlayers()).hasSize(2);
            assertThat(restored.activePlayerOf(new UserId(USER_B)).orElseThrow().getProfile())
                    .contains(new PlayerProfile("상대", "profile/b.png"));
        }
    }

    @Nested
    @DisplayName("방 하나 잠가 읽기")
    class LockById {

        @Mock
        private TypedQuery<RunningPlayerJpaEntity> playerQuery;

        @Test
        @DisplayName("방 행을 PESSIMISTIC_WRITE로 찾아 참가자까지 애그리거트로 되살린다")
        void locksAndRestores() {
            // given
            RunningRoomJpaEntity room = roomEntity();
            given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID, LockModeType.PESSIMISTIC_WRITE))
                    .willReturn(room);
            given(entityManager.createQuery(anyString(), eq(RunningPlayerJpaEntity.class))).willReturn(playerQuery);
            given(playerQuery.setParameter(anyString(), any())).willReturn(playerQuery);
            given(playerQuery.getResultStream()).willReturn(Stream.of(
                    RunningPlayerJpaEntity.joined(301L, room, USER_A, "완두콩", null, new BigDecimal("65.5"))));

            // when
            Optional<RunningRoom> locked = adapter.lockById(new RunningRoomId(ROOM_ID));

            // then
            assertThat(locked).isPresent();
            assertThat(locked.get().getRunningRoomId().value()).isEqualTo(ROOM_ID);
            assertThat(locked.get().activePlayerOf(new UserId(USER_A))).isPresent();
            verify(playerQuery).setParameter("roomIds", List.of(ROOM_ID));
        }

        @Test
        @DisplayName("방 확정이 아직 닿지 않은 방이면 참가자를 읽지 않고 비어 있다")
        void unknownRoom() {
            // given
            given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID, LockModeType.PESSIMISTIC_WRITE))
                    .willReturn(null);

            // when
            Optional<RunningRoom> locked = adapter.lockById(new RunningRoomId(ROOM_ID));

            // then
            assertThat(locked).isEmpty();
            verify(entityManager, never()).createQuery(anyString(), eq(RunningPlayerJpaEntity.class));
        }
    }

    @Nested
    @DisplayName("방 하나 잠그지 않고 읽기")
    class LoadById {

        @Mock
        private TypedQuery<RunningPlayerJpaEntity> playerQuery;

        @Test
        @DisplayName("잠금 없이 방을 찾아 참가자까지 애그리거트로 되살린다")
        void loadsWithoutLock() {
            // given
            RunningRoomJpaEntity room = roomEntity();
            given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(room);
            given(entityManager.createQuery(anyString(), eq(RunningPlayerJpaEntity.class))).willReturn(playerQuery);
            given(playerQuery.setParameter(anyString(), any())).willReturn(playerQuery);
            given(playerQuery.getResultStream()).willReturn(Stream.of(
                    RunningPlayerJpaEntity.joined(301L, room, USER_A, "완두콩", null, new BigDecimal("65.5"))));

            // when
            Optional<RunningRoom> loaded = adapter.loadById(new RunningRoomId(ROOM_ID));

            // then
            assertThat(loaded).isPresent();
            assertThat(loaded.get().getPlayers()).hasSize(1);
            verify(entityManager, never()).find(eq(RunningRoomJpaEntity.class), eq(ROOM_ID), any(LockModeType.class));
        }

        @Test
        @DisplayName("방이 없으면 비어 있다")
        void unknownRoom() {
            // given
            given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(null);

            // when & then
            assertThat(adapter.loadById(new RunningRoomId(ROOM_ID))).isEmpty();
        }
    }

    @Nested
    @DisplayName("오래된 혼자 달리기 방 찾기")
    class LoadStale {

        @Mock
        private TypedQuery<Long> idQuery;

        @Test
        @DisplayName("닫히지 않은 혼자 달리기 방 가운데 기준보다 먼저 시작한 방을 번호 순으로 limit개까지 찾는다")
        void loadsOpenSoloRoomsStartedBefore() {
            // given
            LocalDateTime startedBefore = START_AT.minusHours(6);
            given(entityManager.createQuery(anyString(), eq(Long.class))).willReturn(idQuery);
            given(idQuery.setParameter(anyString(), any())).willReturn(idQuery);
            given(idQuery.setMaxResults(100)).willReturn(idQuery);
            given(idQuery.getResultList()).willReturn(List.of(125L, 126L));

            // when
            List<RunningRoomId> stale = adapter.loadStale(startedBefore, 100);

            // then -> 시작하지 않은 방(MATCHED)도 닫는다 — 혼자 달리기는 확정 뒤 나갈 길이 없다
            assertThat(stale).containsExactly(new RunningRoomId(125L), new RunningRoomId(126L));
            verify(idQuery).setParameter("solo", RunningRoomType.SOLO);
            verify(idQuery).setParameter("open", List.of(RunningRoomStatus.MATCHED, RunningRoomStatus.STARTED));
            verify(idQuery).setParameter("startedBefore", startedBefore);
        }
    }

    @Test
    @DisplayName("상태 저장은 방 상태와 그 참가 행의 상태만 바꾼다")
    void updatesStatus() {
        // given
        RunningRoomJpaEntity roomEntity = roomEntity();
        RunningPlayerJpaEntity playerA = RunningPlayerJpaEntity.joined(301L, roomEntity, USER_A, "완두콩", null,
                new BigDecimal("65.5"));
        given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(roomEntity);
        given(entityManager.find(RunningPlayerJpaEntity.class, 301L)).willReturn(playerA);
        RunningRoom room = confirmedRoom();
        RoomPlayer started = room.start(new UserId(USER_A));

        // when
        adapter.updateStatus(room, started);

        // then
        assertThat(roomEntity.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
        assertThat(playerA.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
        assertThat(playerA.getNickname()).isEqualTo("완두콩");
        verify(entityManager, never()).find(RunningPlayerJpaEntity.class, 302L);
    }

    @Test
    @DisplayName("방 상태 저장은 방 행만 바꾸고 참가 행은 읽지 않는다 — 시작 예약은 참가자를 올리지 않는다")
    void updatesRoomStatusOnly() {
        // given
        RunningRoomJpaEntity roomEntity = roomEntity();
        given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(roomEntity);
        RunningRoom room = confirmedRoom();
        room.startOnSchedule();

        // when
        adapter.updateRoomStatus(room);

        // then
        assertThat(roomEntity.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
        verify(entityManager, never()).find(eq(RunningPlayerJpaEntity.class), any());
    }

    @Test
    @DisplayName("방 닫기 저장은 방 행에 닫힌 상태 · 시각만 남기고 참가 행은 읽지 않는다 — 강제 종료가 아무도 뛰지 않은 방을 닫는다")
    void closesRoomOnly() {
        // given
        RunningRoomJpaEntity roomEntity = roomEntity();
        roomEntity.changeStatus(RunningRoomStatus.STARTED);
        given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(roomEntity);
        RunningRoom room = confirmedRoom();
        room.startOnSchedule();
        LocalDateTime closedAt = START_AT.plusHours(6);
        room.close(false, closedAt);

        // when
        adapter.close(room);

        // then
        assertThat(roomEntity.getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
        assertThat(roomEntity.getCloseAt()).isEqualTo(closedAt);
        verify(entityManager, never()).find(eq(RunningPlayerJpaEntity.class), any());
    }

    @Test
    @DisplayName("프로필 사본 저장은 그 참가 행의 닉네임 · 사진 key만 바꾼다")
    void updatesProfile() {
        // given
        RunningPlayerJpaEntity entity = RunningPlayerJpaEntity.joined(301L, roomEntity(), USER_A, "완두콩", null,
                new BigDecimal("65.5"));
        given(entityManager.find(RunningPlayerJpaEntity.class, 301L)).willReturn(entity);
        RunningRoom room = confirmedRoom();
        RoomPlayer changed = room.changePlayerProfile(new UserId(USER_A), new PlayerProfile("새닉네임", "profile/a.png"));

        // when
        adapter.updateProfile(changed);

        // then
        assertThat(entity.getNickname()).isEqualTo("새닉네임");
        assertThat(entity.getProfileImageKey()).isEqualTo("profile/a.png");
        assertThat(entity.getWeightKg()).isEqualByComparingTo("65.5");
    }

    @Test
    @DisplayName("끝내기 저장은 참가 행에 끝난 상태 · 이유 · 쿨다운 · 시각을 남기고 사용자 사본을 지운다 — 방은 열린 채 둔다")
    void finishesPlayerKeepingRoomOpen() {
        // given -> 상대가 아직 달리는 중이라 방은 닫히지 않는다
        RunningRoomJpaEntity roomEntity = roomEntity();
        roomEntity.changeStatus(RunningRoomStatus.STARTED);
        RunningPlayerJpaEntity playerA = RunningPlayerJpaEntity.joined(301L, roomEntity, USER_A, "완두콩",
                "profile/a.png", new BigDecimal("65.5"));
        given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(roomEntity);
        given(entityManager.find(RunningPlayerJpaEntity.class, 301L)).willReturn(playerA);
        RunningRoom room = confirmedRoom();
        room.start(new UserId(USER_A));
        room.start(new UserId(USER_B));
        LocalDateTime finishedAt = START_AT.plusMinutes(20);
        RoomPlayer finished = room.finish(new UserId(USER_A), 1000, false, 0.8, finishedAt);

        // when
        adapter.finish(room, finished);

        // then -> CHECK(ck_running_player_ended · ck_running_player_profile_cleared)와 같은 짝이다
        assertThat(playerA.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_PENALTY);
        assertThat(playerA.getEndReason()).isEqualTo(RunningPlayerEndReason.EARLY_FINISH);
        assertThat(playerA.getCooldownUntil()).isEqualTo(finishedAt.plusSeconds(1200));
        assertThat(playerA.getDeletedAt()).isEqualTo(finishedAt);
        assertThat(playerA.getNickname()).isNull();
        assertThat(playerA.getProfileImageKey()).isNull();
        assertThat(playerA.getWeightKg()).isNull();
        assertThat(roomEntity.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
        assertThat(roomEntity.getCloseAt()).isNull();
    }

    @Test
    @DisplayName("이탈 저장은 참가 행에 끝난 상태 · 이유 · 쿨다운 · 시각을 남기고 방 인원을 줄인다 — 남은 사람이 있으면 방은 열린 채다")
    void leavesPlayerShrinkingRoom() {
        // given
        RunningRoomJpaEntity roomEntity = roomEntity();
        RunningPlayerJpaEntity playerB = RunningPlayerJpaEntity.joined(302L, roomEntity, USER_B, "콩나물", null,
                new BigDecimal("70.0"));
        given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(roomEntity);
        given(entityManager.find(RunningPlayerJpaEntity.class, 302L)).willReturn(playerB);
        RunningRoom room = confirmedRoom();
        LocalDateTime leftAt = START_AT.minusMinutes(5);
        RoomPlayer left = room.leave(new UserId(USER_B), leftAt);

        // when
        adapter.leave(room, left);

        // then
        assertThat(playerB.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
        assertThat(playerB.getEndReason()).isEqualTo(RunningPlayerEndReason.LEFT_AFTER_CONFIRM);
        assertThat(playerB.getCooldownUntil()).isEqualTo(leftAt.plusSeconds(1200));
        assertThat(playerB.getDeletedAt()).isEqualTo(leftAt);
        assertThat(playerB.getNickname()).isNull();
        assertThat(roomEntity.getCurrentPlayerCount()).isEqualTo(1);
        assertThat(roomEntity.getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
        assertThat(roomEntity.getCloseAt()).isNull();
    }

    @Test
    @DisplayName("마지막 러너의 끝내기 저장은 방의 닫힌 상태 · 시각도 남긴다")
    void finishesLastPlayerClosingRoom() {
        // given
        RunningRoomJpaEntity roomEntity = roomEntity();
        roomEntity.changeStatus(RunningRoomStatus.STARTED);
        RunningPlayerJpaEntity playerA = RunningPlayerJpaEntity.joined(301L, roomEntity, USER_A, "완두콩", null,
                new BigDecimal("65.5"));
        given(entityManager.find(RunningRoomJpaEntity.class, ROOM_ID)).willReturn(roomEntity);
        given(entityManager.find(RunningPlayerJpaEntity.class, 301L)).willReturn(playerA);
        RunningRoom room = confirmedRoom();
        room.start(new UserId(USER_A));
        LocalDateTime finishedAt = START_AT.plusMinutes(30);
        RoomPlayer finished = room.finish(new UserId(USER_A), 5000, false, 0.8, finishedAt);
        room.close(true, finishedAt);

        // when
        adapter.finish(room, finished);

        // then -> 시작하지 않은 B는 JOINED로 남는다 — 강제 종료 예약이 닫는다
        assertThat(playerA.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
        assertThat(playerA.getEndReason()).isEqualTo(RunningPlayerEndReason.COMPLETED);
        assertThat(playerA.getCooldownUntil()).isNull();
        assertThat(roomEntity.getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
        assertThat(roomEntity.getCloseAt()).isEqualTo(finishedAt);
        verify(entityManager, never()).find(RunningPlayerJpaEntity.class, 302L);
    }

    private static RunningRoom confirmedRoom() {
        return RunningRoom.confirm(ROOM_ID, RunningRoomType.MATCH, START_AT, START_AT.minusMinutes(10),
                START_AT.plusHours(6), 5000, 4, new Cooldowns(1200, 1200),
                List.of(new ConfirmedPlayer(301L, USER_A, "완두콩", null, new BigDecimal("65.5")),
                        new ConfirmedPlayer(302L, USER_B, "상대", "profile/b.png", new BigDecimal("70.0"))));
    }

    private static RunningRoomJpaEntity roomEntity() {
        return RunningRoomJpaEntity.confirmed(ROOM_ID, RunningRoomType.MATCH, START_AT, START_AT.minusMinutes(10),
                START_AT.plusHours(6), 5000, 4, 2, 1200, 1200);
    }
}
