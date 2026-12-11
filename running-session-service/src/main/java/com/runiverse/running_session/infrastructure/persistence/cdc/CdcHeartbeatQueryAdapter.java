package com.runiverse.running_session.infrastructure.persistence.cdc;

import com.runiverse.running_session.application.cdc.port.out.LoadLatestCdcHeartbeatPort;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Optional;

// cdc_heartbeats는 커넥터가 쓰는 표라 엔티티가 없다(erd 러닝 DB 「cdc_heartbeats」, running-db-extra.sql) — 네이티브로 마지막 시각만 읽는다
@Component
@RequiredArgsConstructor
public class CdcHeartbeatQueryAdapter implements LoadLatestCdcHeartbeatPort {

    private final EntityManager entityManager;

    @Override
    public Optional<LocalDateTime> loadLatest() {
        Object latest = entityManager.createNativeQuery("SELECT max(created_at) FROM cdc_heartbeats")
                .getSingleResult();
        return Optional.ofNullable(latest).map(CdcHeartbeatQueryAdapter::toLocalDateTime);
    }

    // 드라이버 · Hibernate 설정에 따라 timestamp가 둘 중 하나로 온다
    private static LocalDateTime toLocalDateTime(Object value) {
        if (value instanceof LocalDateTime localDateTime) {
            return localDateTime;
        }
        return ((Timestamp) value).toLocalDateTime();
    }
}
