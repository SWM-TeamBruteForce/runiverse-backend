package com.runiverse.running_service.unit_test.infrastructure.scheduler;

import ch.qos.logback.classic.Level;
import com.runiverse.running_service.application.running.port.in.CountReconcileWindowUsecase;
import com.runiverse.running_service.infrastructure.scheduler.ReconcileWindowRunner;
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
@DisplayName("대조 창 세기 스케줄러 단위 테스트")
class ReconcileWindowRunnerTest {

    @Mock
    private CountReconcileWindowUsecase countReconcileWindowUsecase;

    @InjectMocks
    private ReconcileWindowRunner runner;

    @Test
    @DisplayName("실행되면 대조 창을 센다")
    void counts() {
        // when
        runner.countOnSchedule();

        // then
        verify(countReconcileWindowUsecase).count();
    }

    @Test
    @DisplayName("실패해도 예외를 밖으로 내보내지 않고 원인 예외를 담아 [러닝] ERROR로 남긴다")
    void swallowsAndLogsFailure() {
        // given
        LogCapture log = LogCapture.of(ReconcileWindowRunner.class);
        doThrow(new IllegalStateException("DB 끊김")).when(countReconcileWindowUsecase).count();

        try {
            // when & then
            assertThatCode(() -> runner.countOnSchedule()).doesNotThrowAnyException();
            assertThat(log.messages(Level.ERROR)).containsExactly("[러닝] 대조 창 세기 실패: 처리하지 못한 예외");
            assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
        } finally {
            log.stop();
        }
    }
}
