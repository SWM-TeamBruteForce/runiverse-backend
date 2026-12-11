package com.runiverse.running_session.unit_test.infrastructure.kafka;

import com.runiverse.running_session.domain.running.room.exception.UnsupportedRunningRoomTypeException;
import com.runiverse.running_session.infrastructure.kafka.KafkaConsumerConfig;
import com.runiverse.running_session.infrastructure.kafka.KafkaNamingProperties;
import com.runiverse.running_session.infrastructure.kafka.inbox.InboxArchivedEventAdapter;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import jakarta.persistence.PessimisticLockException;
import org.hibernate.exception.DataException;
import org.hibernate.exception.GenericJDBCException;
import org.hibernate.exception.JDBCConnectionException;
import org.hibernate.exception.LockAcquisitionException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@DisplayName("Kafka 구독 설정 단위 테스트")
@SuppressWarnings("unchecked")
class KafkaConsumerConfigTest {

    private static final String JAAS = "org.apache.kafka.common.security.scram.ScramLoginModule required "
            + "username=\"%s\" password=\"%s\";";

    private static final KafkaNamingProperties NAMING = new KafkaNamingProperties(KafkaNamingProperties.Env.DEV);
    private static final String MESSAGES = "runiverse.kafka.messages";

    @TempDir
    Path tempDir;

    private final InboxArchivedEventAdapter archiveAdapter = mock(InboxArchivedEventAdapter.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @Test
    @DisplayName("접속 값이 모두 있고 CA 파일을 읽을 수 있으면 만들어진다")
    void createsWithConnection() throws IOException {
        // given
        KafkaProperties properties = properties("12.16.16.198:9092", "dev.running-service", "secret", caFile());

        // when & then
        assertThatCode(() -> new KafkaConsumerConfig(properties, NAMING, archiveAdapter, registry)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("켰는데 접속 값이 비어 있으면 빠진 변수 이름을 모두 알리며 기동을 막는다 — 비밀번호 값은 싣지 않는다")
    void rejectsMissingConnection() {
        // given
        KafkaProperties properties = properties("", "", "", "");

        // when & then
        assertThatThrownBy(() -> new KafkaConsumerConfig(properties, NAMING, archiveAdapter, registry))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("KAFKA_BOOTSTRAP_SERVERS")
                .hasMessageContaining("KAFKA_SASL_USERNAME")
                .hasMessageContaining("KAFKA_SASL_PASSWORD")
                .hasMessageContaining("KAFKA_SSL_CA_LOCATION");
    }

    @Test
    @DisplayName("CA 경로가 있어도 파일이 없으면 기동을 막는다 — 마운트를 빠뜨린 경우")
    void rejectsUnreadableCa() {
        // given
        KafkaProperties properties = properties("12.16.16.198:9092", "dev.running-service", "secret",
                tempDir.resolve("missing-ca.pem").toString());

        // when & then
        assertThatThrownBy(() -> new KafkaConsumerConfig(properties, NAMING, archiveAdapter, registry))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("KAFKA_SSL_CA_LOCATION")
                .hasMessageNotContaining("KAFKA_BOOTSTRAP_SERVERS")
                .hasMessageNotContaining("secret");
    }

    @Test
    @DisplayName("평문 접속(E2E · 로컬)이면 계정 · CA 없이 만들어진다")
    void createsWithPlaintextWithoutCredentials() {
        // given
        KafkaProperties properties = properties("kafka:9092", "", "", "");
        properties.getSecurity().setProtocol("PLAINTEXT");

        // when & then
        assertThatCode(() -> new KafkaConsumerConfig(properties, NAMING, archiveAdapter, registry)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("평문 접속이어도 브로커 주소가 비어 있으면 기동을 막는다")
    void rejectsPlaintextWithoutBootstrap() {
        // given
        KafkaProperties properties = properties("", "", "", "");
        properties.getSecurity().setProtocol("PLAINTEXT");

        // when & then
        assertThatThrownBy(() -> new KafkaConsumerConfig(properties, NAMING, archiveAdapter, registry))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("KAFKA_BOOTSTRAP_SERVERS")
                .hasMessageNotContaining("KAFKA_SSL_CA_LOCATION");
    }

    @Test
    @DisplayName("업무 예외는 다시 받지 않고 바로 건너뛴다")
    void skipsBusinessExceptions() throws IOException {
        // given
        DefaultErrorHandler handler = handler();
        ConsumerRecord<?, ?> record = new ConsumerRecord<>("dev.user.changed", 0, 3L, "key", "{}");

        // when & then — true면 복구(건너뜀) 처리가 끝났다는 뜻이다
        assertThat(handler.handleOne(new UnsupportedRunningRoomTypeException(), record, mock(Consumer.class),
                runningContainer())).isTrue();
    }

    @Test
    @DisplayName("예상하지 못한 예외는 다시 받지 않고 건너뛴다 — 다시 받아도 같아 파티션이 멈춘다")
    void skipsUnexpectedExceptions() throws IOException {
        // given — 본문 JSON null의 NPE, 값 문제(SQLState 22: NUL·길이 초과), 제약 위반(SQLState 23)
        List<Exception> unexpected = List.of(
                new NullPointerException(),
                new DataException("invalid byte sequence", new SQLException("0x00", "22021")),
                new DataIntegrityViolationException("check violation", new SQLException("check", "23514")));

        for (Exception e : unexpected) {
            // when & then — true면 복구(건너뜀) 처리가 끝났다는 뜻이다
            assertThat(handler().handleOne(wrapped(e), record(), mock(Consumer.class), runningContainer()))
                    .as(e.getClass().getSimpleName())
                    .isTrue();
        }
    }

    @Test
    @DisplayName("잠깐 생긴 DB 문제는 건너뛰지 않고 다시 받는다 — 연결 끊김·커넥션 풀 대기 초과·잠금 대기·데드락")
    void retriesTransientDatabaseErrors() throws IOException {
        // given — 같은 DB 오류도 나는 자리마다 감싸는 타입이 다르다. 원인의 SQLState로 판정한다
        List<Exception> transientErrors = List.of(
                // 연결 끊김 — 트랜잭션 시작·쿼리 중·커밋 중
                new CannotCreateTransactionException("could not open connection",
                        new JDBCConnectionException("connect", new SQLException("refused", "08001"))),
                new JDBCConnectionException("connection reset", new SQLException("reset", "08006")),
                new TransactionSystemException("commit failed",
                        new DataAccessResourceFailureException("commit", new SQLException("reset", "08006"))),
                // DB 재시작 — 일반 JDBC 예외로 감싸져 온다
                new GenericJDBCException("terminating connection", new SQLException("admin shutdown", "57P01")),
                // 커넥션 풀 대기 초과 — SQLState 없이 온다
                new CannotCreateTransactionException("pool timeout",
                        new SQLTransientConnectionException("Connection is not available, request timed out")),
                // 잠금 대기 초과 · 데드락
                new PessimisticLockException("lock timeout", new SQLException("lock not available", "55P03")),
                new CannotAcquireLockException("deadlock",
                        new LockAcquisitionException("deadlock", new SQLException("deadlock", "40P01"))));

        for (Exception e : transientErrors) {
            // when & then — false면 다시 받도록 되돌렸다는 뜻이다(첫 간격 1초를 기다린다)
            assertThat(handler().handleOne(wrapped(e), record(), mock(Consumer.class), runningContainer()))
                    .as(e.getClass().getSimpleName())
                    .isFalse();
        }
    }

    @Test
    @DisplayName("방 확정을 넘길 때는 실제 원인과 함께 보관 표에 남긴다")
    void archivesRoomConfirmed() throws IOException {
        // given
        UnsupportedRunningRoomTypeException cause = new UnsupportedRunningRoomTypeException();
        ConsumerRecord<?, ?> record = roomConfirmedRecord();

        // when — true면 복구(보관 후 건너뜀)가 끝났다는 뜻이다
        boolean recovered = handler().handleOne(wrapped(cause), record, mock(Consumer.class), runningContainer());

        // then
        assertThat(recovered).isTrue();
        verify(archiveAdapter).archive(same((ConsumerRecord<String, String>) record), same(cause));
        assertThat(failures("running", "running-room.confirmed", "ARCHIVED")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("방 확정이 아닌 토픽은 보관하지 않고 건너뛴다")
    void doesNotArchiveOtherTopics() throws IOException {
        // when
        handler().handleOne(wrapped(new NullPointerException()), record(), mock(Consumer.class), runningContainer());

        // then
        verify(archiveAdapter, never()).archive(any(), any());
        assertThat(failures("running", "user.changed", "SKIPPED")).isEqualTo(1.0);
    }

    @Test
    @DisplayName("방 확정도 잠깐 생긴 DB 문제면 보관하지 않고 다시 받는다")
    void retriesRoomConfirmedOnTransientError() throws IOException {
        // given
        Exception transientError = new JDBCConnectionException("reset", new SQLException("reset", "08006"));

        // when
        boolean recovered = handler().handleOne(wrapped(transientError), roomConfirmedRecord(), mock(Consumer.class),
                runningContainer());

        // then
        assertThat(recovered).isFalse();
        verify(archiveAdapter, never()).archive(any(), any());
        // 다시 받는 동안은 세지 않는다 — 마지막 결과로 한 번만 센다
        assertThat(registry.find(MESSAGES).counters()).isEmpty();
    }

    @Test
    @DisplayName("보관이 실패하면 넘기지 않는다 — 방 확정을 잃지 않게 다시 받는다")
    void doesNotSkipWhenArchiveFails() throws IOException {
        // given
        willThrow(new CannotCreateTransactionException("db down")).given(archiveAdapter).archive(any(), any());
        DefaultErrorHandler handler = handler();

        // when
        boolean recovered = handler.handleOne(wrapped(new UnsupportedRunningRoomTypeException()),
                roomConfirmedRecord(), mock(Consumer.class), runningContainer());

        // then — false면 오프셋을 커밋하지 않고 같은 메시지를 다시 받는다
        assertThat(recovered).isFalse();
        assertThat(registry.find(MESSAGES).counters()).isEmpty();
    }

    @Test
    @DisplayName("리스너가 예외 없이 끝낸 메시지는 가로채기 빈이 성공으로 센다")
    void countsSuccessThroughInterceptor() throws IOException {
        // given
        RecordInterceptor<Object, Object> interceptor = config().kafkaMessageMetricsInterceptor();

        // when
        interceptor.success((ConsumerRecord<Object, Object>) roomConfirmedRecord(), mock(Consumer.class));

        // then
        assertThat(registry.get(MESSAGES).tag("result", "success").tag("reason", "none").counter().count())
                .isEqualTo(1.0);
    }

    private double failures(String domain, String event, String reason) {
        return registry.get(MESSAGES).tag("domain", domain).tag("event", event).tag("result", "failure")
                .tag("reason", reason).counter().count();
    }

    private static ConsumerRecord<?, ?> roomConfirmedRecord() {
        return new ConsumerRecord<>("dev.running-room.confirmed", 1, 7L, "125", "{}");
    }

    private static ConsumerRecord<?, ?> record() {
        return new ConsumerRecord<>("dev.user.changed", 0, 3L, "key", "{}");
    }

    // 리스너에서 난 예외는 컨테이너가 ListenerExecutionFailedException으로 감싸 오류 처리기에 넘긴다
    private static Exception wrapped(Exception cause) {
        return new ListenerExecutionFailedException("listener failed", cause);
    }

    private DefaultErrorHandler handler() throws IOException {
        return (DefaultErrorHandler) config().kafkaErrorHandler();
    }

    private KafkaConsumerConfig config() throws IOException {
        return new KafkaConsumerConfig(properties("12.16.16.198:9092", "dev.running-service", "secret", caFile()),
                NAMING, archiveAdapter, registry);
    }

    private static MessageListenerContainer runningContainer() {
        MessageListenerContainer container = mock(MessageListenerContainer.class);
        given(container.isRunning()).willReturn(true);
        return container;
    }

    private String caFile() throws IOException {
        Path ca = tempDir.resolve("kafka-ca.pem");
        Files.writeString(ca, "-----BEGIN CERTIFICATE-----\n-----END CERTIFICATE-----\n");
        return ca.toString();
    }

    private static KafkaProperties properties(String bootstrap, String username, String password, String caLocation) {
        KafkaProperties properties = new KafkaProperties();
        properties.setBootstrapServers(List.of(bootstrap));
        properties.getProperties().put("sasl.jaas.config", JAAS.formatted(username, password));
        properties.getProperties().put("ssl.truststore.location", caLocation);
        return properties;
    }
}
