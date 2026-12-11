package com.runiverse.running_service.infrastructure.persistence.running;

import com.runiverse.running_service.application.running.port.out.RunningComboReplica;
import com.runiverse.running_service.application.running.port.out.SaveRunningComboReplicaPort;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.hibernate.query.TypedParameterValue;
import org.hibernate.type.StandardBasicTypes;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;

// 방 콤보 사본 — 자연키 충돌을 예외 없이 거르려고 엔티티 저장이 아니라 네이티브 INSERT … ON CONFLICT DO NOTHING이다.
// 번호는 엔티티와 같은 시퀀스에서 받는다 — 시퀀스가 100씩 늘어(allocationSize=100) 한 건에 한 묶음을 쓰지만,
// 받은 값은 다른 인스턴스의 묶음과 겹치지 않는다. 옛 콤보 쓰기(RunningComboPersistenceAdapter)는 따로다
@Component
@RequiredArgsConstructor
public class RunningComboReplicaPersistenceAdapter implements SaveRunningComboReplicaPort {

    private static final String INSERT_IF_ABSENT = """
            INSERT INTO running_combos (running_combo_id, running_room_id, first_user_id, second_user_id,
                                        segment_number, combo_count, first_route_polyline, second_route_polyline,
                                        start_at, end_at, created_at)
            VALUES (nextval('running_combo_seq'), :roomId, :firstUserId, :secondUserId, :segmentNumber, :comboCount,
                    :firstRoutePolyline, :secondRoutePolyline, :startAt, :endAt, :now)
            ON CONFLICT (running_room_id, first_user_id, second_user_id, segment_number) DO NOTHING
            """;

    private final EntityManager entityManager;

    // created_at은 넣는 시각이다(D-112 4) — 읽는 곳이 없다. 저장 시각은 JVM 타임존 기준이다(SQL now()는 DB 세션 타임존)
    @Override
    public void insertIfAbsent(RunningRoomId runningRoomId, List<RunningComboReplica> combos) {
        LocalDateTime now = LocalDateTime.now();
        for (RunningComboReplica combo : combos) {
            entityManager.createNativeQuery(INSERT_IF_ABSENT)
                    .setParameter("roomId", runningRoomId.value())
                    .setParameter("firstUserId", combo.firstUserId().value())
                    .setParameter("secondUserId", combo.secondUserId().value())
                    .setParameter("segmentNumber", combo.segmentNumber())
                    .setParameter("comboCount", combo.comboCount())
                    // null은 타입을 알려 줘야 한다 — 모르면 bytea로 묶여 text 칼럼에 들어가지 않는다
                    .setParameter("firstRoutePolyline", nullableText(combo.firstRoutePolyline()))
                    .setParameter("secondRoutePolyline", nullableText(combo.secondRoutePolyline()))
                    .setParameter("startAt", combo.startAt())
                    .setParameter("endAt", combo.endAt())
                    .setParameter("now", now)
                    .executeUpdate();
        }
    }

    private static TypedParameterValue<String> nullableText(String value) {
        return new TypedParameterValue<>(StandardBasicTypes.STRING, value);
    }
}
