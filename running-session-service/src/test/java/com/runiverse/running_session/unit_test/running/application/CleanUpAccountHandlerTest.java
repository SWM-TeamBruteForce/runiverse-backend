package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.accountcleanup.AccountCleanupSteps;
import com.runiverse.running_session.application.running.command.accountcleanup.CleanUpAccountCommand;
import com.runiverse.running_session.application.running.command.accountcleanup.CleanUpAccountHandler;
import com.runiverse.running_session.application.running.common.RunningFinisher;
import com.runiverse.running_session.application.running.exception.RunningFinishInProgressException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 정리 단위 테스트")
class CleanUpAccountHandlerTest {

    private static final UUID SAGA = UUID.fromString("01a0f2d5-0000-7000-8000-000000000d01");
    private static final UUID USER = UUID.fromString("01a0f2d4-6180-7000-8000-446655440032");
    private static final CleanUpAccountCommand COMMAND = new CleanUpAccountCommand(
            "test.account-cleanup.requested", "evt-1", SAGA, USER, "{}");

    @Mock
    private AccountCleanupSteps accountCleanupSteps;
    @Mock
    private RunningFinisher runningFinisher;

    private CleanUpAccountHandler handler;

    @BeforeEach
    void setUp() {
        handler = new CleanUpAccountHandler(accountCleanupSteps, runningFinisher);
    }

    @Test
    @DisplayName("이미 받은 메시지면 아무것도 하지 않는다")
    void skipsDuplicate() {
        // given
        given(accountCleanupSteps.recordIfFirst(COMMAND)).willReturn(false);

        // when
        handler.handle(COMMAND);

        // then
        verify(accountCleanupSteps, never()).leaveOrFindRunning(any(), any());
        verifyNoInteractions(runningFinisher);
    }

    @Test
    @DisplayName("뛰는 참가가 아니면 단계가 정리를 끝내 끝내기를 부르지 않는다")
    void doesNotFinishWithoutRunner() {
        // given
        given(accountCleanupSteps.recordIfFirst(COMMAND)).willReturn(true);
        given(accountCleanupSteps.leaveOrFindRunning(SAGA, USER)).willReturn(Optional.empty());

        // when
        handler.handle(COMMAND);

        // then
        verifyNoInteractions(runningFinisher);
        verify(accountCleanupSteps, never()).completeWithoutResult(any(), any());
    }

    @Test
    @DisplayName("뛰던 참가는 끝내기로 정산한다 — 정리 완료는 확정 트랜잭션이 쓴다")
    void finishesRunner() {
        // given
        given(accountCleanupSteps.recordIfFirst(COMMAND)).willReturn(true);
        given(accountCleanupSteps.leaveOrFindRunning(SAGA, USER)).willReturn(Optional.of(125L));
        given(runningFinisher.finishForAccountDeletion(125L, USER, SAGA)).willReturn(true);

        // when
        handler.handle(COMMAND);

        // then
        verify(accountCleanupSteps, never()).completeWithoutResult(any(), any());
    }

    @Test
    @DisplayName("그 사이 다른 종료가 끝냈으면 결과 없는 정리 완료를 쓴다")
    void completesWhenAlreadyFinished() {
        // given
        given(accountCleanupSteps.recordIfFirst(COMMAND)).willReturn(true);
        given(accountCleanupSteps.leaveOrFindRunning(SAGA, USER)).willReturn(Optional.of(125L));
        given(runningFinisher.finishForAccountDeletion(125L, USER, SAGA)).willReturn(false);

        // when
        handler.handle(COMMAND);

        // then
        verify(accountCleanupSteps).completeWithoutResult(SAGA, USER);
    }

    @Test
    @DisplayName("다른 연결이 끝내는 중이면 정리 완료 없이 실패한다 — 메인이 같은 saga로 다시 보낸다")
    void failsWhileFinishInProgress() {
        // given
        given(accountCleanupSteps.recordIfFirst(COMMAND)).willReturn(true);
        given(accountCleanupSteps.leaveOrFindRunning(SAGA, USER)).willReturn(Optional.of(125L));
        given(runningFinisher.finishForAccountDeletion(125L, USER, SAGA))
                .willThrow(new RunningFinishInProgressException());

        // when & then
        assertThatThrownBy(() -> handler.handle(COMMAND)).isInstanceOf(RunningFinishInProgressException.class);
        verify(accountCleanupSteps, never()).completeWithoutResult(any(), any());
    }
}
