package com.runiverse.running_service.infrastructure.persistence.running;

import com.runiverse.running_service.application.running.command.reconcile.ReconcileCounts;
import com.runiverse.running_service.application.running.port.out.CountReconcileWindowPort;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

// 메인 사본 쪽 대조 창(D-131) — 세션에서 온 것만 센다. 세션 기록 · 조각 번호는 1,000,000부터라(D-90) 옛 엔진 기록과 갈린다.
// 기본키 범위는 옛 엔진 기록만 빼고, end_at 인덱스가 없어 세션 기록은 창 밖 것까지, 콤보는 옛 엔진 것까지 모두 읽는다. 구간 · 콤보는 메인이 번호를 새로 매겨(D-92) 기록 · 방으로 가른다
@Component
@RequiredArgsConstructor
public class ReconcileWindowCountAdapter implements CountReconcileWindowPort {

    private static final long MIN_RUNNING_DB_ID = 1_000_000L;

    private final EntityManager entityManager;

    @Override
    @Transactional(readOnly = true)
    public ReconcileCounts count(LocalDateTime from, LocalDateTime to) {
        return new ReconcileCounts(
                count("""
                        SELECT count(r) FROM RunningRecordJpaEntity r
                        WHERE r.runningRecordId >= :min AND r.endAt >= :from AND r.endAt < :to
                        """, from, to),
                count("""
                        SELECT count(s) FROM RunningSegmentJpaEntity s
                        WHERE s.record.runningRecordId >= :min AND s.record.endAt >= :from AND s.record.endAt < :to
                        """, from, to),
                count("""
                        SELECT count(sp) FROM RunningSplitJpaEntity sp
                        WHERE sp.segment.record.runningRecordId >= :min
                          AND sp.segment.record.endAt >= :from AND sp.segment.record.endAt < :to
                        """, from, to),
                count("""
                        SELECT count(c) FROM RunningComboJpaEntity c
                        WHERE c.endAt >= :from AND c.endAt < :to
                          AND EXISTS (SELECT 1 FROM RunningRecordJpaEntity r
                                      WHERE r.room = c.room AND r.runningRecordId >= :min)
                        """, from, to));
    }

    private long count(String jpql, LocalDateTime from, LocalDateTime to) {
        return entityManager.createQuery(jpql, Long.class)
                .setParameter("min", MIN_RUNNING_DB_ID)
                .setParameter("from", from)
                .setParameter("to", to)
                .getSingleResult();
    }
}
