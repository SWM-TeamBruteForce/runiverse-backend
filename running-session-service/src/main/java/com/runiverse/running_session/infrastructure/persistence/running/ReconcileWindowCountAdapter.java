package com.runiverse.running_session.infrastructure.persistence.running;

import com.runiverse.running_session.application.running.command.reconcile.ReconcileCounts;
import com.runiverse.running_session.application.running.port.out.CountReconcileWindowPort;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

// 러닝 DB 쪽 대조 창(D-131) — 러닝 DB의 기록은 모두 세션 것이라 전부 센다. 메인 사본 쪽과 같은 창 · 같은 기준이다
@Component
@RequiredArgsConstructor
public class ReconcileWindowCountAdapter implements CountReconcileWindowPort {

    private final EntityManager entityManager;

    @Override
    @Transactional(readOnly = true)
    public ReconcileCounts count(LocalDateTime from, LocalDateTime to) {
        return new ReconcileCounts(
                count("""
                        SELECT count(r) FROM RunningRecordJpaEntity r
                        WHERE r.endAt >= :from AND r.endAt < :to
                        """, from, to),
                count("""
                        SELECT count(s) FROM RunningSegmentJpaEntity s
                        WHERE s.record.endAt >= :from AND s.record.endAt < :to
                        """, from, to),
                count("""
                        SELECT count(sp) FROM RunningSplitJpaEntity sp
                        WHERE sp.segment.record.endAt >= :from AND sp.segment.record.endAt < :to
                        """, from, to),
                count("""
                        SELECT count(c) FROM RunningComboJpaEntity c
                        WHERE c.endAt >= :from AND c.endAt < :to
                        """, from, to));
    }

    private long count(String jpql, LocalDateTime from, LocalDateTime to) {
        return entityManager.createQuery(jpql, Long.class)
                .setParameter("from", from)
                .setParameter("to", to)
                .getSingleResult();
    }
}
