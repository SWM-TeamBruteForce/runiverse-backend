package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.members.BroadcastRunningMembersCommand;
import com.runiverse.running_session.application.running.command.members.BroadcastRunningMembersHandler;
import com.runiverse.running_session.application.running.common.RunningWaitingAssembler;
import com.runiverse.running_session.application.running.port.out.GenerateViewUrlPort;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomMembersPort;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.RunningSessionPort;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.support.FakeRunningConnection;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("대기 멤버 변화 분배 단위 테스트")
class BroadcastRunningMembersHandlerTest {

    private static final Long ROOM_ID = 125L;
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 9, 19, 0);
    private static final UUID A = UUID.fromString("0190a5b4-3c2d-7e1f-8a2b-0000000000a1");
    private static final UUID B = UUID.fromString("0190a5b4-3c2d-7e1f-8a2b-0000000000b2");
    private static final UUID C = UUID.fromString("0190a5b4-3c2d-7e1f-8a2b-0000000000c3");

    @Mock
    private LoadRunningRoomMembersPort loadRunningRoomMembersPort;
    @Mock
    private LoadRunningRoomPort loadRunningRoomPort;
    @Mock
    private GenerateViewUrlPort generateViewUrlPort;
    @Mock
    private RunningSessionPort runningSessionPort;

    private BroadcastRunningMembersHandler handler;

    @BeforeEach
    void setUp() {
        handler = new BroadcastRunningMembersHandler(loadRunningRoomMembersPort, loadRunningRoomPort,
                new RunningWaitingAssembler(generateViewUrlPort), runningSessionPort);
    }

    @Test
    @DisplayName("이 인스턴스에 붙은 그 방 연결에 남은 참가자 목록을 보낸다 — 나간 사람은 빠지고 사진은 서명 주소다")
    void sendsRemainingPlayersToLocalMembers() {
        // given -> C가 방금 나갔다. B는 다른 인스턴스에 붙어 있어 그쪽이 보낸다
        FakeRunningConnection connection = new FakeRunningConnection("a", Instant.now());
        given(loadRunningRoomMembersPort.usersIn(ROOM_ID)).willReturn(Set.of(new UserId(A), new UserId(B)));
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                RunningRoomStatus.MATCHED, active(301, A, "profiles/a.png"), active(302, B, null), left(303, C))));
        given(generateViewUrlPort.generate("profiles/a.png")).willReturn("https://signed.example/a.png");
        given(runningSessionPort.find(new UserId(A))).willReturn(Optional.of(connection));
        given(runningSessionPort.find(new UserId(B))).willReturn(Optional.empty());

        // when
        handler.handle(new BroadcastRunningMembersCommand(ROOM_ID));

        // then
        assertThat(connection.members()).singleElement().satisfies(members -> {
            assertThat(members.runningRoomId()).isEqualTo(ROOM_ID);
            assertThat(members.scheduledStartAt()).isEqualTo(START_AT);
            assertThat(members.targetDistanceMeters()).isEqualTo(5000);
            assertThat(members.players()).containsExactly(
                    new GetRunningWaitingResult.Player(A, "완두콩", "https://signed.example/a.png"),
                    new GetRunningWaitingResult.Player(B, "완두콩", null));
        });
    }

    @Test
    @DisplayName("그 방에 붙은 연결이 없으면 방을 읽지 않는다")
    void skipsWithoutLocalMembers() {
        // given
        given(loadRunningRoomMembersPort.usersIn(ROOM_ID)).willReturn(Set.of());

        // when
        handler.handle(new BroadcastRunningMembersCommand(ROOM_ID));

        // then
        verifyNoInteractions(loadRunningRoomPort, runningSessionPort);
    }

    @Test
    @DisplayName("그새 닫힌 방에는 보내지 않는다 — 대기 화면이 없다")
    void skipsClosedRoom() {
        // given
        given(loadRunningRoomMembersPort.usersIn(ROOM_ID)).willReturn(Set.of(new UserId(A)));
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                RunningRoomStatus.CANCELLED, left(301, A))));

        // when
        handler.handle(new BroadcastRunningMembersCommand(ROOM_ID));

        // then
        verifyNoInteractions(runningSessionPort);
    }

    private static PlayerDraft active(long id, UUID userId, String imageKey) {
        return new PlayerDraft(id, userId, RunningPlayerStatus.JOINED, "완두콩", imageKey, new BigDecimal("68.5"),
                null, null, null);
    }

    private static PlayerDraft left(long id, UUID userId) {
        return new PlayerDraft(id, userId, RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null, null,
                RunningPlayerEndReason.LEFT_AFTER_CONFIRM, START_AT, START_AT.minusMinutes(5));
    }

    private static RunningRoom room(RunningRoomStatus status, PlayerDraft... players) {
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.MATCH)
                .status(status)
                .startAt(START_AT)
                .matchingClosedAt(START_AT.minusMinutes(10))
                .forceFinishAt(START_AT.plusHours(6))
                .closeAt(status.isTerminal() ? START_AT.minusMinutes(1) : null)
                .targetDistance(5000)
                .currentPlayerCount((int) java.util.Arrays.stream(players).filter(p -> p.deletedAt() == null).count())
                .maxPlayerCount(4)
                .leaveCooldownSeconds(1200)
                .earlyFinishCooldownSeconds(1200)
                .players(List.of(players))
                .build();
    }
}
