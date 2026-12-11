package com.runiverse.running_service.unit_test.infrastructure.persistence.running;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.vo.RoomInvitationStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.infrastructure.persistence.running.RunningPersistenceAdapter;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import org.junit.jupiter.api.BeforeEach;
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
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

// 결과 반영의 벌크 UPDATE — 문장의 조건과 값만 본다. 실제 SQL은 E2E가 돌린다(D-110 6)
@ExtendWith(MockitoExtension.class)
@DisplayName("러닝방 어댑터 결과 반영 쓰기 단위 테스트")
class RunningResultWritePersistenceTest {

    private static final RunningRoomId ROOM_ID = new RunningRoomId(125L);
    private static final RunningPlayerId PLAYER_ID = new RunningPlayerId(301L);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 1, 21, 42, 30);

    @Mock
    private EntityManager entityManager;
    @Mock
    private Query query;

    @InjectMocks
    private RunningPersistenceAdapter adapter;

    private UUID userId;

    @BeforeEach
    void setUp() {
        userId = UuidCreator.getTimeOrderedEpoch();
        given(entityManager.createQuery(anyString())).willReturn(query);
        given(query.setParameter(anyString(), any())).willReturn(query);
    }

    @Test
    @DisplayName("최종 상태는 잠근 참가 번호 한 행에 상태와 수정 시각만 적는다")
    void writesResultStatus() {
        // given
        ArgumentCaptor<String> jpql = ArgumentCaptor.forClass(String.class);

        // when
        adapter.writeResultStatus(PLAYER_ID, RunningPlayerStatus.COMPLETED, NOW);

        // then
        verify(entityManager).createQuery(jpql.capture());
        assertThat(jpql.getValue())
                .contains("SET player.status = :status, player.updatedAt = :now")
                .contains("WHERE player.runningPlayerId = :playerId");
        verify(query).setParameter("status", RunningPlayerStatus.COMPLETED);
        verify(query).setParameter("now", NOW);
        verify(query).setParameter("playerId", 301L);
        verify(query).executeUpdate();
    }

    @Test
    @DisplayName("자리 풀기는 끝나지 않은 신청과 그 참가 번호의 연결된 배정 행만 고친다")
    void releasesSeat() {
        // given
        ArgumentCaptor<String> jpql = ArgumentCaptor.forClass(String.class);

        // when
        adapter.releaseSeat(ROOM_ID, new UserId(userId), PLAYER_ID, NOW);

        // then
        verify(entityManager, times(2)).createQuery(jpql.capture());
        assertThat(jpql.getAllValues().get(0))
                .contains("SET player.deletedAt = :now, player.updatedAt = :now")
                .contains("player.deletedAt IS NULL");
        assertThat(jpql.getAllValues().get(1))
                .contains("SET session.connected = false, session.updatedAt = :now")
                .contains("session.room.runningRoomId = :roomId")
                .contains("session.userId = :userId")
                .contains("session.runningPlayerId = :playerId")
                .contains("session.connected = true");
        verify(query).setParameter("userId", userId);
        verify(query).setParameter("roomId", 125L);
        verify(query, times(2)).setParameter("playerId", 301L);
        verify(query, times(2)).executeUpdate();
    }

    @Test
    @DisplayName("초대는 그 방에서 수락한 받는 사람의 행만 LEFT로 바꾼다")
    void marksInvitationLeft() {
        // given
        ArgumentCaptor<String> jpql = ArgumentCaptor.forClass(String.class);

        // when
        adapter.markInvitationLeft(ROOM_ID, new UserId(userId), NOW);

        // then
        verify(entityManager).createQuery(jpql.capture());
        assertThat(jpql.getValue())
                .contains("SET invitation.status = :left, invitation.updatedAt = :now")
                .contains("invitation.inviteeId = :inviteeId")
                .contains("invitation.status = :accepted");
        verify(query).setParameter("left", RoomInvitationStatus.LEFT);
        verify(query).setParameter("accepted", RoomInvitationStatus.ACCEPTED);
        verify(query).setParameter("inviteeId", userId);
    }

    @Test
    @DisplayName("방 닫기는 끝 상태가 아닐 때만 상태 · 닫힌 시각 · 수정 시각을 적고, 적었으면 true다")
    void closesOpenRoom() {
        // given
        given(query.executeUpdate()).willReturn(1);
        ArgumentCaptor<String> jpql = ArgumentCaptor.forClass(String.class);
        LocalDateTime closedAt = NOW.minusSeconds(20);

        // when
        boolean closed = adapter.closeIfOpen(ROOM_ID, RunningRoomStatus.FINISHED, closedAt, NOW);

        // then
        assertThat(closed).isTrue();
        verify(entityManager).createQuery(jpql.capture());
        assertThat(jpql.getValue())
                .contains("SET room.status = :status, room.closeAt = :closedAt, room.updatedAt = :now")
                .contains("room.status NOT IN :terminal");
        verify(query).setParameter("status", RunningRoomStatus.FINISHED);
        verify(query).setParameter("closedAt", closedAt);
        verify(query).setParameter("terminal", List.of(RunningRoomStatus.FINISHED, RunningRoomStatus.CANCELLED));
    }

    @Test
    @DisplayName("이미 닫힌 방이면 0행이라 false다 — 끝 상태를 되돌리지 않는다")
    void doesNotReopenClosedRoom() {
        // given
        given(query.executeUpdate()).willReturn(0);

        // when
        boolean closed = adapter.closeIfOpen(ROOM_ID, RunningRoomStatus.CANCELLED, NOW, NOW);

        // then
        assertThat(closed).isFalse();
    }
}
