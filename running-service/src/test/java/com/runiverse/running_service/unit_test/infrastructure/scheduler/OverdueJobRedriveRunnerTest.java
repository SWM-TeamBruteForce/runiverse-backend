package com.runiverse.running_service.unit_test.infrastructure.scheduler;

import ch.qos.logback.classic.Level;
import com.runiverse.running_service.application.scheduling.port.in.RedriveOverdueJobsUsecase;
import com.runiverse.running_service.infrastructure.scheduler.OverdueJobRedriveRunner;
import com.runiverse.running_service.support.LogCapture;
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
@DisplayName("밀린 예약 다시 실행 스케줄러 단위 테스트")
class OverdueJobRedriveRunnerTest {

    @Mock
    private RedriveOverdueJobsUsecase redriveOverdueJobsUsecase;

    @InjectMocks
    private OverdueJobRedriveRunner runner;

    @Test
    @DisplayName("실행되면 다시 돌리기를 부른다")
    void runsRedrive() {
        // when
        runner.redriveOnSchedule();

        // then
        verify(redriveOverdueJobsUsecase).redrive();
    }

    @Test
    @DisplayName("실패해도 예외를 밖으로 내보내지 않고 원인 예외를 담아 [예약] ERROR로 남긴다")
    void swallowsAndLogsFailure() {
        // given -> 스케줄러 스레드로 예외가 새면 다음 실행까지 함께 죽는다
        LogCapture log = LogCapture.of(OverdueJobRedriveRunner.class);
        doThrow(new IllegalStateException("DB 끊김")).when(redriveOverdueJobsUsecase).redrive();

        try {
            // when & then
            assertThatCode(() -> runner.redriveOnSchedule()).doesNotThrowAnyException();
            assertThat(log.messages(Level.ERROR)).containsExactly("[예약] 밀린 예약 다시 실행 실패: 처리하지 못한 예외");
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }
}
