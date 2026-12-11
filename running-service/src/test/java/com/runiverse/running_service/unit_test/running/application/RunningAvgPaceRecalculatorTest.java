package com.runiverse.running_service.unit_test.running.application;

import com.runiverse.running_service.application.common.port.out.UpdateUserAvgPacePort;
import com.runiverse.running_service.application.running.common.RunningAvgPaceRecalculator;
import com.runiverse.running_service.application.running.port.out.LoadRecentRunningPacesPort;
import com.runiverse.running_service.application.running.port.out.RecentRunningPace;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.user.vo.AvgPace;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("평균 페이스 다시 계산 단위 테스트")
class RunningAvgPaceRecalculatorTest {

    private static final UserId USER_ID = new UserId(UUID.fromString("01a0f2d4-6180-7000-8000-446655440015"));
    private static final int SAMPLE_SIZE = 5;

    @Mock
    private LoadRecentRunningPacesPort loadRecentRunningPacesPort;

    @Mock
    private UpdateUserAvgPacePort updateUserAvgPacePort;

    private RunningAvgPaceRecalculator recalculator;

    @BeforeEach
    void setUp() {
        recalculator = new RunningAvgPaceRecalculator(loadRecentRunningPacesPort, updateUserAvgPacePort);
    }

    @Test
    @DisplayName("최근 기록이 5건에 못 미치면 온보딩 입력값을 그대로 둔다")
    void keepsOnboardingPaceBelowSampleSize() {
        // given
        givenRecent(pace(5_000, 1_500), pace(5_000, 1_500), pace(5_000, 1_500), pace(5_000, 1_500));

        // when
        recalculator.recalculate(USER_ID);

        // then
        verifyNoInteractions(updateUserAvgPacePort);
    }

    @Test
    @DisplayName("5건이 차면 기록별 페이스의 평균이 아니라 거리 합과 시간 합으로 낸다")
    void usesTotalsOfRecentFive() {
        // given -> 21,000m를 6,400초에 뛰었다 → 304초/km. 기록별 페이스의 산술 평균은 320초다
        givenRecent(pace(10_000, 3_000), pace(5_000, 1_500), pace(3_000, 900), pace(2_000, 600),
                pace(1_000, 400));

        // when
        recalculator.recalculate(USER_ID);

        // then
        verify(updateUserAvgPacePort).updateAvgPace(USER_ID, new AvgPace(304));
    }

    @Test
    @DisplayName("온보딩 페이스 상한(1,800초)을 넘으면 상한으로 맞춘다")
    void clampsToUpperBound() {
        // given -> 기록 페이스는 3,600까지 허용한다
        givenRecent(pace(1_000, 2_000), pace(1_000, 2_000), pace(1_000, 2_000), pace(1_000, 2_000),
                pace(1_000, 2_000));

        // when
        recalculator.recalculate(USER_ID);

        // then
        verify(updateUserAvgPacePort).updateAvgPace(USER_ID, new AvgPace(1_800));
    }

    @Test
    @DisplayName("온보딩 페이스 하한(120초)보다 빠르면 하한으로 맞춘다")
    void clampsToLowerBound() {
        // given -> 1km를 100초 — 100초/km
        givenRecent(pace(1_000, 100), pace(1_000, 100), pace(1_000, 100), pace(1_000, 100),
                pace(1_000, 100));

        // when
        recalculator.recalculate(USER_ID);

        // then
        verify(updateUserAvgPacePort).updateAvgPace(USER_ID, new AvgPace(120));
    }

    private void givenRecent(RecentRunningPace... recent) {
        given(loadRecentRunningPacesPort.loadRecent(USER_ID, SAMPLE_SIZE)).willReturn(List.of(recent));
    }

    private static RecentRunningPace pace(int distanceMeters, int durationSeconds) {
        return new RecentRunningPace(distanceMeters, durationSeconds);
    }
}
