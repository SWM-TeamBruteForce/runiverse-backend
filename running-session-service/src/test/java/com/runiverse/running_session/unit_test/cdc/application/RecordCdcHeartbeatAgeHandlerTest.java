package com.runiverse.running_session.unit_test.cdc.application;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.cdc.command.heartbeat.RecordCdcHeartbeatAgeHandler;
import com.runiverse.running_session.application.cdc.port.out.LoadLatestCdcHeartbeatPort;
import com.runiverse.running_session.application.cdc.port.out.RecordCdcMetricPort;
import com.runiverse.running_session.support.LogCapture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 DB 커넥터 heartbeat 나이 재기 단위 테스트")
class RecordCdcHeartbeatAgeHandlerTest {

    @Mock
    private LoadLatestCdcHeartbeatPort loadLatestCdcHeartbeatPort;

    @Mock
    private RecordCdcMetricPort recordCdcMetricPort;

    @InjectMocks
    private RecordCdcHeartbeatAgeHandler handler;

    @Test
    @DisplayName("마지막 heartbeat 뒤 지난 시간을 넣는다")
    void recordsAgeSinceLatest() {
        // given
        given(loadLatestCdcHeartbeatPort.loadLatest()).willReturn(Optional.of(LocalDateTime.now().minusSeconds(90)));

        // when
        handler.record();

        // then -> 잰 순간과 now 사이 몇 ms가 더해질 수 있다
        ArgumentCaptor<Duration> age = ArgumentCaptor.forClass(Duration.class);
        verify(recordCdcMetricPort).heartbeatAge(age.capture());
        assertThat(age.getValue()).isBetween(Duration.ofSeconds(90), Duration.ofSeconds(95));
        verify(recordCdcMetricPort, never()).heartbeatMissing();
    }

    @Test
    @DisplayName("heartbeat가 앱 시계보다 앞서 있으면 0으로 넣는다")
    void clampsFutureToZero() {
        // given -> 커넥터 · DB와 앱의 시계가 조금 어긋날 수 있다
        given(loadLatestCdcHeartbeatPort.loadLatest()).willReturn(Optional.of(LocalDateTime.now().plusSeconds(5)));

        // when
        handler.record();

        // then
        verify(recordCdcMetricPort).heartbeatAge(Duration.ZERO);
    }

    @Test
    @DisplayName("heartbeat가 한 줄도 없으면 없음으로 넣고 [CDC] WARN을 남긴다")
    void recordsMissingWhenEmpty() {
        // given
        LogCapture log = LogCapture.of(RecordCdcHeartbeatAgeHandler.class);
        given(loadLatestCdcHeartbeatPort.loadLatest()).willReturn(Optional.empty());

        try {
            // when
            handler.record();

            // then
            verify(recordCdcMetricPort).heartbeatMissing();
            verify(recordCdcMetricPort, never()).heartbeatAge(any());
            assertThat(log.messages(Level.WARN)).containsExactly("[CDC] heartbeat 없음: 러닝 DB 커넥터가 heartbeat를 한 번도 쓰지 않음");
        } finally {
            log.stop();
        }
    }
}
