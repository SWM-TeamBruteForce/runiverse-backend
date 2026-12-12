package com.runiverse.running_service.infrastructure.persistence.running;

import com.runiverse.running_service.application.recordcard.port.out.ExistsOwnRunningRecordPort;
import com.runiverse.running_service.application.recordcard.port.out.LoadRunningSummaryPort;
import com.runiverse.running_service.application.recordcard.port.out.LockOwnRunningRecordPort;
import com.runiverse.running_service.application.recordcard.port.out.RecordCardMusicRequest.RunningSummary;
import com.runiverse.running_service.application.running.port.out.LoadMyRunningRecordsPort;
import com.runiverse.running_service.application.running.port.out.LoadRecentRunningPacesPort;
import com.runiverse.running_service.application.running.port.out.LoadSegmentPolylinesPort;
import com.runiverse.running_service.application.running.port.out.RecentRunningPace;
import com.runiverse.running_service.application.running.port.out.RunningRecordRow;
import com.runiverse.running_service.domain.common.vo.RunningRecordId;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.Tuple;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Component
@RequiredArgsConstructor
public class RunningRecordPersistenceAdapter implements LoadRecentRunningPacesPort, LoadMyRunningRecordsPort, ExistsOwnRunningRecordPort, LockOwnRunningRecordPort, LoadRunningSummaryPort, LoadSegmentPolylinesPort {

    private static final List<RunningPlayerStatus> STARTED_STATUSES =
            Arrays.stream(RunningPlayerStatus.values())
                    .filter(RunningPlayerStatus::hasStartedRunning)
                    .toList();
    private final EntityManager entityManager;

    @Override
    public boolean existsOwnedBy(RunningRecordId runningRecordId, UserId userId) {
        // PK로 한 행만 본다. 주인 대조와 숨긴 방 제외를 같은 조건에 건다 —
        // 셋 중 무엇이 틀렸는지 가르지 않으므로(모두 404) 한 번에 묻는다.
        // 숨긴 방 조건은 기록 목록(loadByPeriod)과 같다
        return entityManager.createQuery("""
                        SELECT COUNT(record)
                        FROM RunningRecordJpaEntity record
                        WHERE record.runningRecordId = :runningRecordId
                          AND record.userId = :userId
                          AND record.room.deletedAt IS NULL
                        """, Long.class)
                .setParameter("runningRecordId", runningRecordId.value())
                .setParameter("userId", userId.value())
                .getSingleResult() > 0;
    }

    @Override
    public boolean lockOwnedBy(RunningRecordId runningRecordId, UserId userId) {
        // 카드 쓰기의 잠금 — 기록 행 하나만 잠근다. 숨긴 방 조건을 조인(record.room.deletedAt)으로 걸면
        // FOR UPDATE가 방 행까지 잠가 채팅·매칭이 거는 방 잠금과 부딪힌다 — 서브쿼리로 걸어 방 행은 잠그지 않는다
        return !entityManager.createQuery("""
                        SELECT record.runningRecordId
                        FROM RunningRecordJpaEntity record
                        WHERE record.runningRecordId = :runningRecordId
                          AND record.userId = :userId
                          AND NOT EXISTS (
                              SELECT 1 FROM RunningRoomJpaEntity room
                              WHERE room = record.room AND room.deletedAt IS NOT NULL)
                        """, Long.class)
                .setParameter("runningRecordId", runningRecordId.value())
                .setParameter("userId", userId.value())
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList()
                .isEmpty();
    }

    @Override
    public Optional<RunningSummary> load(RunningRecordId runningRecordId) {
        // 음악 생성 요청에 실을 수치만 읽는다 — 작성 확정이 이 행을 잠근 같은 트랜잭션에서 부른다. PK로 한 행이다
        return entityManager.createQuery("""
                        SELECT record.totalDistance, record.totalDuration, record.avgPace, record.avgCadence,
                               record.startAt, record.weatherCode, record.temperature, record.totalElevationGain
                        FROM RunningRecordJpaEntity record
                        WHERE record.runningRecordId = :runningRecordId
                        """, Tuple.class)
                .setParameter("runningRecordId", runningRecordId.value())
                .getResultList().stream()
                .findFirst()
                .map(row -> new RunningSummary(
                        row.get(0, Integer.class), row.get(1, Integer.class), row.get(2, Integer.class),
                        row.get(3, Integer.class), row.get(4, LocalDateTime.class), row.get(5, Integer.class),
                        row.get(6, BigDecimal.class), row.get(7, Integer.class)));
    }

    @Override
    public List<RecentRunningPace> loadRecent(UserId userId, int limit) {
        // idx_running_record_user(user_id, start_at)를 탄다.
        // 같은 트랜잭션에서 방금 만든 기록도 이 쿼리 앞의 자동 flush로 함께 보인다.
        // start_at이 겹치면 순서가 흔들리므로 id로 한 번 더 가른다
        return entityManager.createQuery("""
                        SELECT NEW com.runiverse.running_service.application.running.port.out.RecentRunningPace(
                            record.totalDistance, record.totalDuration)
                        FROM RunningRecordJpaEntity record
                        WHERE record.userId = :userId
                        ORDER BY record.startAt DESC, record.runningRecordId DESC
                        """, RecentRunningPace.class)
                .setParameter("userId", userId.value())
                .setMaxResults(limit)
                .getResultList();
    }

    @Override
    public List<RunningRecordRow> loadByPeriod(UserId userId, LocalDateTime startInclusive,
                                               LocalDateTime endExclusive) {
        // 숨긴 방의 기록은 목록에서도 뺀다 — 결과 조회가 그 방을 없는 방으로 본다.
        // 붙은 기록 카드를 함께 읽는다 — 기록 하나에 카드는 많아야 하나라(uk_record_card_running_record) 행이 늘지 않는다
        return entityManager.createQuery("""
                        SELECT NEW com.runiverse.running_service.application.running.port.out.RunningRecordRow(
                            record.runningRecordId, record.room.runningRoomId, record.room.type,
                            (SELECT COUNT(player)
                             FROM RunningRoomSessionJpaEntity session
                             JOIN RunningPlayerJpaEntity player
                                 ON player.runningPlayerId = session.runningPlayerId
                             WHERE session.room = record.room
                               AND player.status IN :startedStatuses),
                            record.startAt, record.totalDistance, record.totalDuration, record.avgPace,
                            record.totalElevationGain, card.recordCardId, card.thumbnailImageKey, card.activityType)
                        FROM RunningRecordJpaEntity record
                        LEFT JOIN RecordCardJpaEntity card ON card.runningRecord = record
                        WHERE record.userId = :userId
                          AND record.room.deletedAt IS NULL
                          AND record.startAt >= :startInclusive
                          AND record.startAt < :endExclusive
                        ORDER BY record.startAt, record.runningRecordId
                        """, RunningRecordRow.class)
                .setParameter("userId", userId.value())
                .setParameter("startedStatuses", STARTED_STATUSES)
                .setParameter("startInclusive", startInclusive)
                .setParameter("endExclusive", endExclusive)
                .getResultList();
    }

    // 기록마다 조각 polyline을 번호순으로 모은다 — 기록마다 따로 부르면 기록 수만큼 쿼리가 나간다.
    // uk_running_segment_record_number(running_record_id, segment_number)가 조회와 정렬을 맡는다
    @Override
    public Map<Long, List<String>> loadSegmentPolylines(Collection<Long> recordIds) {
        return entityManager.createQuery("""
                        SELECT segment.record.runningRecordId AS recordId,
                            segment.routePolyline AS routePolyline
                        FROM RunningSegmentJpaEntity segment
                        WHERE segment.record.runningRecordId IN :recordIds
                        ORDER BY segment.record.runningRecordId, segment.segmentNumber
                        """, Tuple.class)
                .setParameter("recordIds", recordIds)
                .getResultList()
                .stream()
                .collect(Collectors.groupingBy(
                        segment -> segment.get("recordId", Long.class),
                        Collectors.mapping(segment -> segment.get("routePolyline", String.class),
                                Collectors.toList())));
    }
}
