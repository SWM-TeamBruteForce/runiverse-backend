package com.runiverse.running_session.unit_test.infrastructure.scheduler;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.cdc.port.in.RecordCdcHeartbeatAgeUsecase;
import com.runiverse.running_session.infrastructure.scheduler.CdcHeartbeatAgeRunner;
import com.runiverse.running_session.support.LogCapture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 DB 커넥터 heartbeat 나이 스케줄러 단위 테스트")
class CdcHeartbeatAgeRunnerTest {

    @Mock
    private RecordCdcHeartbeatAgeUsecase recordCdcHeartbeatAgeUsecase;

    @InjectMocks
    private CdcHeartbeatAgeRunner runner;

    @Test
    @DisplayName("실행되면 heartbeat 나이를 잰다")
    void recordsAge() {
        // when
        runner.recordOnSchedule();

        // then
        verify(recordCdcHeartbeatAgeUsecase).record();
    }

    @Test
    @DisplayName("실패해도 예외를 밖으로 내보내지 않고 원인 예외를 담아 [CDC] ERROR로 남긴다")
    void swallowsAndLogsFailure() {
        // given
        LogCapture log = LogCapture.of(CdcHeartbeatAgeRunner.class);
        doThrow(new IllegalStateException("DB 끊김")).when(recordCdcHeartbeatAgeUsecase).record();

        try {
            // when & then
            assertThatCode(() -> runner.recordOnSchedule()).doesNotThrowAnyException();
            assertThat(log.messages(Level.ERROR)).containsExactly("[CDC] heartbeat 나이 재기 실패: 처리하지 못한 예외");
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }
}
