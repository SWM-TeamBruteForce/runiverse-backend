package com.runiverse.running_session.infrastructure.persistence.running;

import com.runiverse.running_session.application.running.port.out.CloseRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.FinishRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.LeaveRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.LoadRoomsOfActivePlayerPort;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.LoadStaleSoloRoomsPort;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.SaveConfirmedRoomPort;
import com.runiverse.running_session.application.running.port.out.UpdatePlayerProfilePort;
import com.runiverse.running_session.application.running.port.out.UpdateRunningRoomStatusPort;
import com.runiverse.running_session.application.running.port.out.UpdateRunningStatusPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.metric.vo.Distance;
import com.runiverse.running_session.domain.running.player.vo.PlayerProfile;
import com.runiverse.running_session.domain.running.player.vo.Weight;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

// 러닝방 · 참가 행 — 방과 참가자를 한 애그리거트로 읽고 쓴다
@Component
@RequiredArgsConstructor
public class RunningRoomPersistenceAdapter
        implements SaveConfirmedRoomPort, LoadRoomsOfActivePlayerPort, UpdatePlayerProfilePort,
        LockRunningRoomPort, UpdateRunningStatusPort, LoadRunningRoomPort, FinishRunningPlayerPort,
        UpdateRunningRoomStatusPort, CloseRunningRoomPort, LoadStaleSoloRoomsPort, LeaveRunningPlayerPort {

    // 번호는 메인 것이라 PK 충돌이 곧 '이미 있는 방'이다. 충돌을 예외로 받으면 그 트랜잭션(inbox 기록)을 더 쓸 수 없어
    // ON CONFLICT로 넘긴다. 저장 시각은 JVM 타임존 값을 넣는다 — SQL now()는 DB 세션 타임존이다
    private static final String INSERT_ROOM_IF_ABSENT = """
            INSERT INTO running_rooms (running_room_id, type, status, start_at, matching_closed_at, force_finish_at,
                                       close_at, target_distance, max_player_count, current_player_count,
                                       leave_cooldown_seconds, early_finish_cooldown_seconds, created_at, updated_at)
            VALUES (:runningRoomId, :type, :status, :startAt, :matchingClosedAt, :forceFinishAt,
                    NULL, :targetDistance, :maxPlayerCount, :currentPlayerCount,
                    :leaveCooldownSeconds, :earlyFinishCooldownSeconds, :now, :now)
            ON CONFLICT (running_room_id) DO NOTHING
            """;

    private final EntityManager entityManager;

    @Override
    public boolean saveIfAbsent(RunningRoom room) {
        Long roomId = room.getRunningRoomId().value();
        LocalDateTime now = LocalDateTime.now();
        int inserted = entityManager.createNativeQuery(INSERT_ROOM_IF_ABSENT)
                .setParameter("runningRoomId", roomId)
                .setParameter("type", room.getType().name())
                .setParameter("status", room.getStatus().name())
                .setParameter("startAt", room.getStartAt())
                .setParameter("matchingClosedAt", room.getMatchingClosedAt().orElse(null))
                .setParameter("forceFinishAt", room.getForceFinishAt().orElse(null))
                .setParameter("targetDistance", room.getTargetDistance().map(Distance::meters).orElse(null))
                .setParameter("maxPlayerCount", room.getPlayerCount().max())
                .setParameter("currentPlayerCount", room.getPlayerCount().current())
                .setParameter("leaveCooldownSeconds", room.getCooldowns().leaveSeconds())
                .setParameter("earlyFinishCooldownSeconds", room.getCooldowns().earlyFinishSeconds())
                .setParameter("now", now)
                .executeUpdate();
        if (inserted == 0) {
            return false;
        }

        // 방을 방금 넣었으니 참가자 번호도 처음이다 — 다른 방에 같은 번호가 있으면 PK 예외로 올라가 보관된다
        RunningRoomJpaEntity roomReference = entityManager.getReference(RunningRoomJpaEntity.class, roomId);
        for (RoomPlayer player : room.getPlayers()) {
            PlayerProfile profile = player.getProfile().orElseThrow();
            entityManager.persist(RunningPlayerJpaEntity.joined(player.getRunningPlayerId().value(), roomReference,
                    player.getUserId().value(), profile.nickname(), profile.getProfileImageKey().orElse(null),
                    player.getWeight().map(Weight::kg).orElseThrow()));
        }
        return true;
    }

    @Override
    public List<RunningRoom> loadForUpdate(UserId userId) {
        List<Long> roomIds = entityManager.createQuery("""
                        select p.room.runningRoomId from RunningPlayerJpaEntity p
                        where p.userId = :userId and p.deletedAt is null
                        """, Long.class)
                .setParameter("userId", userId.value())
                .getResultList();
        if (roomIds.isEmpty()) {
            return List.of();
        }

        // 방 번호 순으로 잠근다 — 엔진이 같은 방을 잠그는 일과 순서가 갈리지 않게
        List<RunningRoomJpaEntity> rooms = entityManager.createQuery("""
                        select r from RunningRoomJpaEntity r
                        where r.runningRoomId in :roomIds
                        order by r.runningRoomId
                        """, RunningRoomJpaEntity.class)
                .setParameter("roomIds", roomIds)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
        Map<Long, List<RunningPlayerJpaEntity>> playersByRoom = loadPlayers(roomIds).stream()
                .collect(Collectors.groupingBy(player -> player.getRoom().getRunningRoomId()));
        return rooms.stream()
                .map(room -> toDomain(room, playersByRoom.getOrDefault(room.getRunningRoomId(), List.of())))
                .toList();
    }

    @Override
    public void updateProfile(RoomPlayer player) {
        PlayerProfile profile = player.getProfile().orElseThrow();
        // 바로 앞의 loadForUpdate가 영속성 컨텍스트에 올려 둔 행이다 — 변경 감지로 저장된다
        entityManager.find(RunningPlayerJpaEntity.class, player.getRunningPlayerId().value())
                .changeProfile(profile.nickname(), profile.getProfileImageKey().orElse(null));
    }

    @Override
    public Optional<RunningRoom> lockById(RunningRoomId runningRoomId) {
        RunningRoomJpaEntity room = entityManager.find(RunningRoomJpaEntity.class, runningRoomId.value(),
                LockModeType.PESSIMISTIC_WRITE);
        if (room == null) {
            return Optional.empty();
        }
        return Optional.of(toDomain(room, loadPlayers(List.of(room.getRunningRoomId()))));
    }

    @Override
    public Optional<RunningRoom> loadById(RunningRoomId runningRoomId) {
        RunningRoomJpaEntity room = entityManager.find(RunningRoomJpaEntity.class, runningRoomId.value());
        if (room == null) {
            return Optional.empty();
        }
        return Optional.of(toDomain(room, loadPlayers(List.of(room.getRunningRoomId()))));
    }

    @Override
    public void updateStatus(RunningRoom room, RoomPlayer player) {
        // 바로 앞의 lockById가 영속성 컨텍스트에 올려 둔 행이다 — 변경 감지로 저장된다
        entityManager.find(RunningRoomJpaEntity.class, room.getRunningRoomId().value())
                .changeStatus(room.getStatus());
        entityManager.find(RunningPlayerJpaEntity.class, player.getRunningPlayerId().value())
                .changeStatus(player.getStatus());
    }

    @Override
    public void updateRoomStatus(RunningRoom room) {
        // 바로 앞의 lockById가 영속성 컨텍스트에 올려 둔 행이다 — 변경 감지로 저장된다
        entityManager.find(RunningRoomJpaEntity.class, room.getRunningRoomId().value())
                .changeStatus(room.getStatus());
    }

    @Override
    public List<RunningRoomId> loadStale(LocalDateTime startedBefore, int limit) {
        return entityManager.createQuery("""
                        select r.runningRoomId from RunningRoomJpaEntity r
                        where r.type = :solo and r.status in :open and r.startAt < :startedBefore
                        order by r.runningRoomId
                        """, Long.class)
                .setParameter("solo", RunningRoomType.SOLO)
                .setParameter("open", List.of(RunningRoomStatus.MATCHED, RunningRoomStatus.STARTED))
                .setParameter("startedBefore", startedBefore)
                .setMaxResults(limit)
                .getResultList()
                .stream()
                .map(RunningRoomId::new)
                .toList();
    }

    @Override
    public void close(RunningRoom room) {
        // 바로 앞의 lockById가 영속성 컨텍스트에 올려 둔 행이다 — 변경 감지로 저장된다
        entityManager.find(RunningRoomJpaEntity.class, room.getRunningRoomId().value())
                .close(room.getStatus(), room.getCloseAt().orElseThrow());
    }

    @Override
    public void leave(RunningRoom room, RoomPlayer player) {
        // 바로 앞의 lockById가 영속성 컨텍스트에 올려 둔 행이다 — 변경 감지로 저장된다
        RunningRoomJpaEntity roomEntity = entityManager.find(RunningRoomJpaEntity.class, room.getRunningRoomId().value());
        roomEntity.changeCurrentPlayerCount(room.getPlayerCount().current());
        room.getCloseAt().ifPresent(closeAt -> roomEntity.close(room.getStatus(), closeAt));
        entityManager.find(RunningPlayerJpaEntity.class, player.getRunningPlayerId().value())
                .end(player.getStatus(), player.getEndReason().orElseThrow(), player.getCooldownUntil().orElse(null),
                        player.getDeletedAt().orElseThrow());
    }

    @Override
    public void finish(RunningRoom room, RoomPlayer player) {
        // 바로 앞의 lockById가 영속성 컨텍스트에 올려 둔 행이다 — 변경 감지로 저장된다.
        // 방은 마지막 러너가 끝낼 때만 닫히고, 그 밖에는 STARTED 그대로라 건드리지 않는다
        RunningRoomJpaEntity roomEntity = entityManager.find(RunningRoomJpaEntity.class, room.getRunningRoomId().value());
        room.getCloseAt().ifPresent(closeAt -> roomEntity.close(room.getStatus(), closeAt));
        entityManager.find(RunningPlayerJpaEntity.class, player.getRunningPlayerId().value())
                .end(player.getStatus(), player.getEndReason().orElseThrow(), player.getCooldownUntil().orElse(null),
                        player.getDeletedAt().orElseThrow());
    }

    private List<RunningPlayerJpaEntity> loadPlayers(List<Long> roomIds) {
        return entityManager.createQuery("""
                        select p from RunningPlayerJpaEntity p
                        where p.room.runningRoomId in :roomIds
                        order by p.runningPlayerId
                        """, RunningPlayerJpaEntity.class)
                .setParameter("roomIds", roomIds)
                .getResultStream()
                .toList();
    }

    private static RunningRoom toDomain(RunningRoomJpaEntity room, List<RunningPlayerJpaEntity> players) {
        return RunningRoom.builder()
                .runningRoomId(room.getRunningRoomId())
                .type(room.getType())
                .status(room.getStatus())
                .startAt(room.getStartAt())
                .matchingClosedAt(room.getMatchingClosedAt())
                .forceFinishAt(room.getForceFinishAt())
                .closeAt(room.getCloseAt())
                .targetDistance(room.getTargetDistance())
                .currentPlayerCount(room.getCurrentPlayerCount())
                .maxPlayerCount(room.getMaxPlayerCount())
                .leaveCooldownSeconds(room.getLeaveCooldownSeconds())
                .earlyFinishCooldownSeconds(room.getEarlyFinishCooldownSeconds())
                .players(players.stream().map(RunningRoomPersistenceAdapter::toDraft).toList())
                .build();
    }

    private static PlayerDraft toDraft(RunningPlayerJpaEntity player) {
        return new PlayerDraft(player.getRunningPlayerId(), player.getUserId(), player.getStatus(),
                player.getNickname(), player.getProfileImageKey(), player.getWeightKg(), player.getEndReason(),
                player.getCooldownUntil(), player.getDeletedAt());
    }
}
