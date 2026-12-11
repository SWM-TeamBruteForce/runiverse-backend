package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.ready.BroadcastRunningReadyCommand;
import com.runiverse.running_session.application.running.command.ready.BroadcastRunningReadyHandler;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomMembersPort;
import com.runiverse.running_session.application.running.port.out.RunningReadyNotice;
import com.runiverse.running_session.application.running.port.out.RunningSessionPort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.support.FakeRunningConnection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
@DisplayName("곧 시작 통지 분배 단위 테스트")
class BroadcastRunningReadyHandlerTest {

    private static final Long ROOM_ID = 125L;
    private static final UserId A = new UserId(UUID.fromString("0190a5b4-3c2d-7e1f-8a2b-0000000000a1"));
    private static final UserId B = new UserId(UUID.fromString("0190a5b4-3c2d-7e1f-8a2b-0000000000b2"));

    @Mock
    private LoadRunningRoomMembersPort loadRunningRoomMembersPort;
    @Mock
    private RunningSessionPort runningSessionPort;

    private BroadcastRunningReadyHandler handler;

    @BeforeEach
    void setUp() {
        handler = new BroadcastRunningReadyHandler(loadRunningRoomMembersPort, runningSessionPort);
    }

    @Test
    @DisplayName("이 인스턴스에 붙은 그 방 연결 모두에게 보내고, 남은 시간은 지금 기준으로 잰다")
    void sendsToLocalMembersWithRemainingTime() {
        // given -> B는 다른 인스턴스에 붙어 있다 — 그쪽이 같은 메시지를 받아 보낸다
        FakeRunningConnection connection = new FakeRunningConnection("a", Instant.now());
        LocalDateTime startAt = LocalDateTime.now().plusSeconds(10);
        given(loadRunningRoomMembersPort.usersIn(ROOM_ID)).willReturn(Set.of(A, B));
        given(runningSessionPort.find(A)).willReturn(Optional.of(connection));
        given(runningSessionPort.find(B)).willReturn(Optional.empty());

        // when
        handler.handle(new BroadcastRunningReadyCommand(ROOM_ID, startAt));

        // then
        assertThat(connection.readies()).singleElement().satisfies(notice -> {
            assertThat(notice.runningRoomId()).isEqualTo(ROOM_ID);
            assertThat(notice.scheduledStartAt()).isEqualTo(startAt);
            assertThat(notice.startsInMs()).isBetween(9_000L, 10_000L);
        });
    }

    @Test
    @DisplayName("시작 시각이 지났으면 남은 시간을 0으로 보낸다 — 앱이 바로 시작한다")
    void clampsPastStartToZero() {
        // given
        FakeRunningConnection connection = new FakeRunningConnection("a", Instant.now());
        LocalDateTime startAt = LocalDateTime.now().minusSeconds(3);
        given(loadRunningRoomMembersPort.usersIn(ROOM_ID)).willReturn(Set.of(A));
        given(runningSessionPort.find(A)).willReturn(Optional.of(connection));

        // when
        handler.handle(new BroadcastRunningReadyCommand(ROOM_ID, startAt));

        // then
        assertThat(connection.readies()).extracting(RunningReadyNotice::startsInMs).containsExactly(0L);
    }
}
