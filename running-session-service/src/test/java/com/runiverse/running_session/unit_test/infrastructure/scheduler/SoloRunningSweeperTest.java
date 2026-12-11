package com.runiverse.running_session.unit_test.infrastructure.scheduler;

import com.runiverse.running_session.application.running.port.in.SweepStaleSoloRoomsUsecase;
import com.runiverse.running_session.infrastructure.scheduler.SoloRunningSweeper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("혼자 달리기 청소기 스케줄러 단위 테스트")
class SoloRunningSweeperTest {

    @Mock
    private SweepStaleSoloRoomsUsecase sweepStaleSoloRoomsUsecase;

    @Test
    @DisplayName("주기마다 청소를 부른다")
    void delegatesSweep() {
        // when
        new SoloRunningSweeper(sweepStaleSoloRoomsUsecase).sweep();

        // then
        verify(sweepStaleSoloRoomsUsecase).sweep();
    }

    @Test
    @DisplayName("청소가 터져도 스케줄러로 올리지 않는다 — 다음 주기는 그대로 돈다")
    void swallowsFailureWithLog() {
        // given
        willThrow(new IllegalStateException("db down")).given(sweepStaleSoloRoomsUsecase).sweep();

        // when & then
        assertThatCode(() -> new SoloRunningSweeper(sweepStaleSoloRoomsUsecase).sweep()).doesNotThrowAnyException();
    }
}
