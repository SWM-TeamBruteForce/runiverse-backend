package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishRunningRoomCommand;
import com.runiverse.running_session.application.running.command.solosweep.SoloSweepProperties;
import com.runiverse.running_session.application.running.command.solosweep.SweepStaleSoloRoomsHandler;
import com.runiverse.running_session.application.running.port.in.ForceFinishRunningRoomUsecase;
import com.runiverse.running_session.application.running.port.out.LoadStaleSoloRoomsPort;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("혼자 달리기 청소기 단위 테스트")
class SweepStaleSoloRoomsHandlerTest {

    private static final SoloSweepProperties PROPERTIES =
            new SoloSweepProperties(Duration.ofMinutes(1), Duration.ofHours(6), 100);

    @Mock
    private LoadStaleSoloRoomsPort loadStaleSoloRoomsPort;

    @Mock
    private ForceFinishRunningRoomUsecase forceFinishRunningRoomUsecase;

    private SweepStaleSoloRoomsHandler handler;

    @BeforeEach
    void setUp() {
        handler = new SweepStaleSoloRoomsHandler(loadStaleSoloRoomsPort, forceFinishRunningRoomUsecase, PROPERTIES);
    }

    @Test
    @DisplayName("시작 + 6시간보다 먼저 시작한 방을 batch만큼 찾는다 (D-122)")
    void loadsRoomsStartedBeforeOffset() {
        // given
        given(loadStaleSoloRoomsPort.loadStale(any(), anyInt())).willReturn(List.of());

        // when
        handler.sweep();

        // then -> 찾을 방이 없으면 아무것도 닫지 않는다
        ArgumentCaptor<LocalDateTime> startedBefore = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(loadStaleSoloRoomsPort).loadStale(startedBefore.capture(), eq(100));
        assertThat(startedBefore.getValue())
                .isCloseTo(LocalDateTime.now().minusHours(6), within(5, ChronoUnit.SECONDS));
        verifyNoInteractions(forceFinishRunningRoomUsecase);
    }

    @Test
    @DisplayName("찾은 방마다 강제 종료와 같은 정리를 돌린다 — 노쇼는 제재 없이, 러너는 워커가 끝낸다")
    void forceFinishesEachRoom() {
        // given
        given(loadStaleSoloRoomsPort.loadStale(any(), anyInt()))
                .willReturn(List.of(new RunningRoomId(125L), new RunningRoomId(126L)));
        given(forceFinishRunningRoomUsecase.handle(any()))
                .willReturn(Optional.of(LocalDateTime.now().plusMinutes(1)));

        // when
        handler.sweep();

        // then -> 다시 걸 시각은 쓰지 않는다 — 다음 주기가 다시 본다
        verify(forceFinishRunningRoomUsecase).handle(new ForceFinishRunningRoomCommand(125L));
        verify(forceFinishRunningRoomUsecase).handle(new ForceFinishRunningRoomCommand(126L));
    }

    @Test
    @DisplayName("한 방이 실패해도 던지지 않고 나머지 방을 닫는다")
    void continuesAfterFailure() {
        // given -> 첫 방의 잠금 안 단계가 DB 오류로 터졌다
        given(loadStaleSoloRoomsPort.loadStale(any(), anyInt()))
                .willReturn(List.of(new RunningRoomId(125L), new RunningRoomId(126L)));
        willThrow(new IllegalStateException("db down"))
                .given(forceFinishRunningRoomUsecase).handle(new ForceFinishRunningRoomCommand(125L));

        // when
        handler.sweep();

        // then -> 터진 방은 닫히지 않아 다음 주기에 다시 온다
        verify(forceFinishRunningRoomUsecase).handle(new ForceFinishRunningRoomCommand(126L));
    }
}
