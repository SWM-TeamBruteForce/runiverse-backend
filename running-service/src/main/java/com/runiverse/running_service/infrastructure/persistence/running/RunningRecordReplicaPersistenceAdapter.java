package com.runiverse.running_service.infrastructure.persistence.running;

import com.runiverse.running_service.application.running.port.out.RunningRecordOwner;
import com.runiverse.running_service.application.running.port.out.RunningRecordReplica;
import com.runiverse.running_service.application.running.port.out.SaveRunningRecordReplicaPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import lombok.RequiredArgsConstructor;
import org.hibernate.query.TypedParameterValue;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

// 세션 결과의 기록 사본 — 기록 · 조각은 받은 번호(1,000,000 이상, D-90)를 그대로 넣는다. 엔티티가 IDENTITY라
// persist로는 번호를 줄 수 없어 네이티브 INSERT다. 구간은 메인 시퀀스라 기존 엔티티로 넣는다(D-111 6).
// 같은 번호가 있으면 넣지 않는다 — 다시 받은 결과가 예외 없이 지나간다. 다른 유일 제약((방, 사용자) · (기록, 조각 순번))에
// 걸리면 예외라 그 결과는 보관된다(계약 위반)
@Component
@RequiredArgsConstructor
public class RunningRecordReplicaPersistenceAdapter implements SaveRunningRecordReplicaPort {

    private static final String INSERT_RECORD = """
            INSERT INTO running_records (running_record_id, running_room_id, user_id, avg_pace, total_distance,
                                         total_duration, avg_cadence, total_elevation_gain, total_calories,
                                         gps_track_key, weather_code, temperature, start_at, end_at, created_at)
            VALUES (:recordId, :roomId, :userId, :avgPace, :totalDistance, :totalDuration, :avgCadence,
                    :totalElevationGain, :totalCalories, :gpsTrackKey, :weatherCode, :temperature, :startAt, :endAt,
                    :createdAt)
            ON CONFLICT (running_record_id) DO NOTHING
            """;
    private static final String INSERT_SEGMENT = """
            INSERT INTO running_segments (running_segment_id, running_record_id, segment_number, route_polyline,
                                          created_at)
            VALUES (:segmentId, :recordId, :segmentNumber, :routePolyline, :createdAt)
            ON CONFLICT (running_segment_id) DO NOTHING
            """;
    // hibernate.jdbc.batch_size와 맞춰야 실제로 묶여 나간다 — 끝내기 저장(RunningRecordPersistenceAdapter)과 같다
    private static final int BATCH_SIZE = 100;

    private final EntityManager entityManager;

    // created_at은 확정 시각이다(D-112 4) — 같은 기록을 언제 받아도 같은 값이 남는다
    @Override
    public boolean insertRecordIfAbsent(RunningRecordReplica record) {
        int inserted = entityManager.createNativeQuery(INSERT_RECORD)
                .setParameter("recordId", record.runningRecordId())
                .setParameter("roomId", record.runningRoomId().value())
                .setParameter("userId", record.userId().value())
                .setParameter("avgPace", record.avgPace())
                .setParameter("totalDistance", record.totalDistance())
                .setParameter("totalDuration", record.totalDuration())
                // null은 타입을 알려 줘야 한다 — 모르면 bytea로 묶여 integer 칼럼에 들어가지 않는다
                .setParameter("avgCadence", nullableInteger(record.avgCadence()))
                .setParameter("totalElevationGain", nullableInteger(record.totalElevationGain()))
                .setParameter("totalCalories", record.totalCalories())
                .setParameter("gpsTrackKey", record.gpsTrackKey())
                .setParameter("weatherCode", record.weatherCode())
                .setParameter("temperature", record.temperature())
                .setParameter("startAt", record.startAt())
                .setParameter("endAt", record.endAt())
                .setParameter("createdAt", record.finalizedAt())
                .executeUpdate();
        return inserted == 1;
    }

    // uk_running_record_room_user가 아니라 PK로 찾는다 — 번호의 주인을 묻는 것이다
    @Override
    public Optional<RunningRecordOwner> loadRecordOwner(long runningRecordId) {
        return entityManager.createQuery("""
                        SELECT record.room.runningRoomId AS roomId, record.userId AS userId
                        FROM RunningRecordJpaEntity record
                        WHERE record.runningRecordId = :recordId
                        """, Tuple.class)
                .setParameter("recordId", runningRecordId)
                .getResultStream()
                .findFirst()
                .map(row -> new RunningRecordOwner(
                        new RunningRoomId(row.get("roomId", Long.class)),
                        new UserId(row.get("userId", UUID.class))));
    }

    // 조각은 몇 개뿐이라 한 문장씩 넣는다
    @Override
    public void insertSegmentsIfAbsent(RunningRecordReplica record) {
        for (RunningRecordReplica.Segment segment : record.segments()) {
            entityManager.createNativeQuery(INSERT_SEGMENT)
                    .setParameter("segmentId", segment.runningSegmentId())
                    .setParameter("recordId", record.runningRecordId())
                    .setParameter("segmentNumber", segment.segmentNumber())
                    .setParameter("routePolyline", segment.routePolyline())
                    .setParameter("createdAt", record.finalizedAt())
                    .executeUpdate();
        }
    }

    @Override
    public Map<Long, Long> loadSegmentRecordIds(Collection<Long> runningSegmentIds) {
        if (runningSegmentIds.isEmpty()) {
            return Map.of();
        }
        return entityManager.createQuery("""
                        SELECT segment.runningSegmentId AS segmentId, segment.record.runningRecordId AS recordId
                        FROM RunningSegmentJpaEntity segment
                        WHERE segment.runningSegmentId IN :segmentIds
                        """, Tuple.class)
                .setParameter("segmentIds", runningSegmentIds)
                .getResultStream()
                .collect(Collectors.toMap(row -> row.get("segmentId", Long.class),
                        row -> row.get("recordId", Long.class)));
    }

    // 구간 created_at은 넣는 시각이다(@CreationTimestamp, D-112 4) — 읽는 곳이 없다
    @Override
    public void insertSplits(RunningRecordReplica record) {
        int persisted = 0;
        for (RunningRecordReplica.Split split : record.splits()) {
            // 방금 네이티브로 넣은 조각이다 — SELECT 없이 FK 값만 쓰는 프록시로 가리킨다
            RunningSegmentJpaEntity segment =
                    entityManager.getReference(RunningSegmentJpaEntity.class, split.runningSegmentId());
            entityManager.persist(RunningSplitJpaEntity.create(segment, split.splitNumber(), split.avgPace(),
                    split.distance(), split.duration(), split.avgCadence(), split.elevationChange(),
                    split.calories(), split.routeStartIndex(), split.routeEndIndex(),
                    split.startAt(), split.endAt()));
            // 42 km면 4천 개가 넘는다 — 컨텍스트에 쌓아 두면 메모리와 flush 비용이 같이 커진다
            if (++persisted % BATCH_SIZE == 0) {
                entityManager.flush();
                entityManager.clear();
            }
        }
    }

    private static TypedParameterValue<Integer> nullableInteger(Integer value) {
        return new TypedParameterValue<>(StandardBasicTypes.INTEGER, value);
    }
}
