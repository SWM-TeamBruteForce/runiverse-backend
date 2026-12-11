package com.runiverse.running_service.unit_test.running.application;

import com.runiverse.running_service.application.running.common.SessionRoomStartPolicy;
import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.runiverse.running_service.domain.running.engine.vo.RunningEngine;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("세션 방 시작 판정 단위 테스트")
class SessionRoomStartPolicyTest {

    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 10, 19, 0);

    @Mock
    private LoadRunningEnginePort loadRunningEnginePort;

    @InjectMocks
    private SessionRoomStartPolicy policy;

    @Test
    @DisplayName("세션 엔진이면 확정된 방은 시작 시각부터 시작한 방이다")
    void startsAtStartTimeOnSession() {
        // given
        given(loadRunningEnginePort.load()).willReturn(RunningEngine.SESSION);

        // when & then -> 경계(시작 시각 정각)도 시작이다
        assertThat(policy.hasStarted(RunningRoomStatus.MATCHED, START_AT, START_AT)).isTrue();
    }

    @Test
    @DisplayName("시작 시각 전이면 시작하지 않았다 — 스위치도 읽지 않는다")
    void notStartedBeforeStartTime() {
        // when & then
        assertThat(policy.hasStarted(RunningRoomStatus.MATCHED, START_AT, START_AT.minusNanos(1))).isFalse();
        verifyNoInteractions(loadRunningEnginePort);
    }

    @Test
    @DisplayName("옛 엔진이면 시각으로 보지 않는다 — 방 상태가 STARTED로 넘어간다")
    void notStartedOnLegacy() {
        // given
        given(loadRunningEnginePort.load()).willReturn(RunningEngine.LEGACY);

        // when & then
        assertThat(policy.hasStarted(RunningRoomStatus.MATCHED, START_AT, START_AT.plusHours(1))).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = RunningRoomStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "MATCHED")
    @DisplayName("확정된 방이 아니면 부르는 쪽이 방 상태로 판정한다")
    void ignoresOtherStatuses(RunningRoomStatus status) {
        // when & then
        assertThat(policy.hasStarted(status, START_AT, START_AT.plusHours(1))).isFalse();
        verifyNoInteractions(loadRunningEnginePort);
    }
}
