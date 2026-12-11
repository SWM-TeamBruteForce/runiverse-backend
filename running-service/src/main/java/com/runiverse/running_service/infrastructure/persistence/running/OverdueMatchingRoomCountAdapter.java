package com.runiverse.running_service.infrastructure.persistence.running;

import com.runiverse.running_service.application.scheduling.port.out.CountOverdueMatchingRoomsPort;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

// 마감 누락 점검(D-71 · D-128) — 숨긴 방(deleted_at)도 센다. 숨겨도 마감되지 않은 방은 남은 참가자를 묶는다
@Component
@RequiredArgsConstructor
public class OverdueMatchingRoomCountAdapter implements CountOverdueMatchingRoomsPort {

    private final EntityManager entityManager;

    @Override
    public long countOverdue(LocalDateTime matchStartBefore, LocalDateTime inviteStartBefore) {
        return entityManager.createQuery("""
                        SELECT count(room)
                        FROM RunningRoomJpaEntity room
                        WHERE room.status = :matching
                          AND ((room.type = :match AND room.startAt < :matchStartBefore)
                            OR (room.type = :invite AND room.startAt < :inviteStartBefore))
                        """, Long.class)
                .setParameter("matching", RunningRoomStatus.MATCHING)
                .setParameter("match", RunningRoomType.MATCH)
                .setParameter("invite", RunningRoomType.INVITE)
                .setParameter("matchStartBefore", matchStartBefore)
                .setParameter("inviteStartBefore", inviteStartBefore)
                .getSingleResult();
    }
}
