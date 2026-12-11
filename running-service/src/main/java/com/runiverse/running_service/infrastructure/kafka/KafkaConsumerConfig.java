package com.runiverse.running_service.infrastructure.kafka;

import com.runiverse.running_service.infrastructure.kafka.inbox.InboxArchivedEventAdapter;
import io.lettuce.core.RedisBusyException;
import io.lettuce.core.RedisCommandTimeoutException;
import io.lettuce.core.RedisConnectionException;
import io.lettuce.core.RedisLoadingException;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.util.backoff.FixedBackOff;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

// 다른 서비스의 이벤트 구독 설정 — 구독을 켰을 때만 만든다.
// 접속 값은 빈 기본값이라(끈 환경도 떠야 해서) 켰는데 비어 있으면 여기서 기동을 막는다 — 조용히 구독하지 않는 일을 막는다.
// 처리 실패: 잠깐 생긴 DB · Redis 문제만 오프셋을 커밋하지 않고 끝없이 다시 받는다.
// 그 밖의 예외는 모두 ERROR를 남기고 넘어간다 — 다시 받아도 같아서, 파티션이 하나라 멈추면 뒤 이벤트가 모두 밀린다.
// 러닝 결과 · 방 콤보 · 탈퇴 정리 완료는 넘기기 전에 보관 표(inbox_archived_events)에 남긴다 — 넘긴 결과는 메인 사본에 없고
// 넘긴 정리 완료는 사용자를 탈퇴 처리 중에 남겨 사람이 다시 넣어야 한다.
// 보관이 실패하면(DB 끊김) 넘기지 않고 다시 받는다 — 한 바퀴가 커넥션 대기(5초)만큼 걸린다. 음악 완료는 지금처럼 로그만 남긴다
@Slf4j
@Configuration
@ConditionalOnBooleanProperty("kafka.consumer.enabled")
public class KafkaConsumerConfig {

    private static final long INITIAL_INTERVAL_MS = 1_000;
    private static final double MULTIPLIER = 2.0;
    // max.poll.interval.ms(기본 5분)보다 짧아야 한다 — 기다리는 동안 그룹에서 빠지지 않게
    private static final long MAX_INTERVAL_MS = 60_000;
    // 원인 체인을 따라갈 최대 깊이 — 원인이 순환하는 예외에서 멈추지 않는 일을 막는다
    private static final int MAX_CAUSE_DEPTH = 20;

    private static final String RUNNING_ROOM_RESULT_TOPIC = "running-room.result";
    private static final String ACCOUNT_CLEANUP_COMPLETED_TOPIC = "account-cleanup.completed";
    private static final String PLAINTEXT = "PLAINTEXT";

    private final InboxArchivedEventAdapter inboxArchivedEventAdapter;
    private final KafkaMessageMeter kafkaMessageMeter;
    private final Set<String> archivedTopics;

    public KafkaConsumerConfig(KafkaProperties kafkaProperties, KafkaNamingProperties kafkaNamingProperties,
                               InboxArchivedEventAdapter inboxArchivedEventAdapter, MeterRegistry meterRegistry) {
        requireConnection(kafkaProperties);
        this.inboxArchivedEventAdapter = inboxArchivedEventAdapter;
        this.kafkaMessageMeter = new KafkaMessageMeter(meterRegistry, kafkaNamingProperties);
        this.archivedTopics = Set.of(kafkaNamingProperties.topic(RUNNING_ROOM_RESULT_TOPIC),
                kafkaNamingProperties.topic(ACCOUNT_CLEANUP_COMPLETED_TOPIC));
    }

    // Spring Boot가 이 빈을 리스너 컨테이너에 건다
    @Bean
    public CommonErrorHandler kafkaErrorHandler() {
        // 횟수 제한 없이 1초부터 두 배씩, 최대 60초 간격으로 다시 받는다 — DB · Redis가 돌아오면 이어서 처리한다
        ExponentialBackOff backOff = new ExponentialBackOff(INITIAL_INTERVAL_MS, MULTIPLIER);
        backOff.setMaxInterval(MAX_INTERVAL_MS);
        // 넘긴 메시지는 토픽에 남는다(7일) — 이 로그의 위치로 찾아 다시 넣을 수 있다
        DefaultErrorHandler handler = new DefaultErrorHandler(this::recover, backOff);
        // 잠깐 생긴 문제만 위 간격으로 다시 받고(null = 기본 간격), 나머지는 다시 받지 않고 바로 넘긴다
        handler.setBackOffFunction((record, e) -> isTransientError(e) ? null : new FixedBackOff(0L, 0L));
        return handler;
    }

    // Spring Boot가 하나뿐인 이 빈을 리스너 컨테이너에 건다 — 성공한 메시지를 센다
    @Bean
    public RecordInterceptor<Object, Object> kafkaMessageMetricsInterceptor() {
        return new KafkaMessageMetricsInterceptor(kafkaMessageMeter);
    }

    // 다시 받지 않을 메시지 — 러닝 결과 · 탈퇴 정리 완료 토픽이면 보관하고, 모두 위치를 남기고 넘긴다(토픽에서 찾을 수 있다)
    @SuppressWarnings("unchecked")
    private void recover(ConsumerRecord<?, ?> record, Exception e) {
        Throwable cause = unwrap(e);
        if (archivedTopics.contains(record.topic())) {
            inboxArchivedEventAdapter.archive((ConsumerRecord<String, String>) record, cause);
            // 보관이 실패하면 예외가 올라가 다시 받는다 — 세지 않는다
            kafkaMessageMeter.failure(record.topic(), KafkaMessageMeter.Reason.ARCHIVED);
            log.error("[공통] Kafka 메시지 보관 후 건너뜀: 다시 받지 않는 예외 - topic={}, partition={}, offset={}, key={}",
                    record.topic(), record.partition(), record.offset(), record.key(), cause);
            return;
        }
        kafkaMessageMeter.failure(record.topic(), KafkaMessageMeter.Reason.SKIPPED);
        log.error("[공통] Kafka 메시지 처리 건너뜀: 다시 받지 않는 예외 - topic={}, partition={}, offset={}, key={}",
                record.topic(), record.partition(), record.offset(), record.key(), cause);
    }

    // 리스너 예외는 컨테이너가 감싸서 온다 — 보관 표에는 실제 원인을 적는다
    private static Throwable unwrap(Exception e) {
        return e instanceof ListenerExecutionFailedException && e.getCause() != null ? e.getCause() : e;
    }

    // 원인 체인을 따라가며 가른다 — 같은 끊김도 나는 자리(트랜잭션 시작·쿼리·커밋, Redis 명령)마다
    // 감싸는 예외 타입이 달라, 맨 바깥 타입으로는 빠짐없이 고를 수 없다
    static boolean isTransientError(Throwable e) {
        Throwable current = e;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (isTransientDbError(current) || isTransientRedisError(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static boolean isTransientDbError(Throwable e) {
        // 커넥션 풀 대기 초과는 SQLState 없이 온다 — 타입으로 본다
        if (e instanceof SQLTransientException || e instanceof SQLRecoverableException) {
            return true;
        }
        return e instanceof SQLException sql && isTransientSqlState(sql.getSQLState());
    }

    // 08 연결 오류 · 40 데드락·직렬화 실패 · 55P03 잠금 대기 초과 · 57 DB 재시작·관리자 종료·문장 취소
    private static boolean isTransientSqlState(String sqlState) {
        return sqlState != null
                && (sqlState.startsWith("08") || sqlState.startsWith("40")
                || sqlState.startsWith("57") || sqlState.equals("55P03"));
    }

    // 연결 실패 · 명령 시간 초과(끊긴 동안 쌓인 명령도 다시 붙지 못하면 여기로 온다) · 재시작 직후 적재 중(LOADING) ·
    // 다른 스크립트 실행 중(BUSY). 스크립트 오류 등 나머지 Redis 오류는 다시 받아도 같아 넘긴다
    private static boolean isTransientRedisError(Throwable e) {
        return e instanceof RedisConnectionFailureException
                || e instanceof RedisConnectionException
                || e instanceof RedisCommandTimeoutException
                || e instanceof RedisLoadingException
                || e instanceof RedisBusyException;
    }

    private static void requireConnection(KafkaProperties properties) {
        List<String> missing = new ArrayList<>();
        if (properties.getBootstrapServers().stream().allMatch(String::isBlank)) {
            missing.add("KAFKA_BOOTSTRAP_SERVERS");
        }
        // 평문 브로커(E2E · 로컬 compose)는 계정 · CA를 쓰지 않는다 — 운영 기본값(SASL_SSL)은 아래를 모두 본다
        if (PLAINTEXT.equalsIgnoreCase(properties.getSecurity().getProtocol())) {
            failIfMissing(missing);
            return;
        }
        String jaasConfig = properties.getProperties().getOrDefault("sasl.jaas.config", "");
        if (jaasConfig.contains("username=\"\"")) {
            missing.add("KAFKA_SASL_USERNAME");
        }
        if (jaasConfig.contains("password=\"\"")) {
            missing.add("KAFKA_SASL_PASSWORD");
        }
        String caLocation = properties.getProperties().getOrDefault("ssl.truststore.location", "");
        if (caLocation.isBlank() || !Files.isReadable(Path.of(caLocation))) {
            missing.add("KAFKA_SSL_CA_LOCATION");
        }
        failIfMissing(missing);
    }

    private static void failIfMissing(List<String> missing) {
        if (!missing.isEmpty()) {
            throw new IllegalStateException("kafka.consumer.enabled=true인데 Kafka 접속 값이 없거나 읽을 수 없습니다: " + missing);
        }
    }
}
