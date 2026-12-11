package com.runiverse.running_session.unit_test.running.application;

import org.junit.jupiter.api.BeforeEach;
import com.runiverse.running_session.application.running.common.RunningWaitingAssembler;
import com.runiverse.running_session.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_session.application.running.exception.RunningNotWaitableException;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.port.out.GenerateViewUrlPort;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingHandler;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingQuery;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

@ExtendWith(MockitoExtension.class)
@DisplayName("확정 뒤 대기 입장 핸들러 단위 테스트")
class GetRunningWaitingHandlerTest {

    private static final long ROOM_ID = 125L;
    private static final UUID USER_A = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UUID USER_B = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f36");
    private static final UUID USER_C = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f37");
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 8, 20, 0);

    @Mock
    private LoadRunningRoomPort loadRunningRoomPort;
    @Mock
    private GenerateViewUrlPort generateViewUrlPort;

    private GetRunningWaitingHandler handler;

    // 목록 조립은 멤버 변화와 함께 쓰는 실물이다 — 서명만 흉내 낸다
    @BeforeEach
    void setUp() {
        handler = new GetRunningWaitingHandler(loadRunningRoomPort, new RunningWaitingAssembler(generateViewUrlPort));
    }

    @Test
    @DisplayName("시작 시각 · 목표와 끝나지 않은 참가자를 싣는다 — 사진은 key가 있을 때만 서명 주소, 나간 사람은 빠진다")
    void listsActivePlayers() {
        // given -> C는 확정 뒤 이미 나갔다
        PlayerDraft left = ended(303, USER_C);
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                RunningRoomStatus.MATCHED,
                joined(301, USER_A, "완두콩", "profiles/301.png"),
                joined(302, USER_B, "상대", null),
                left)));
        given(generateViewUrlPort.generate("profiles/301.png")).willReturn("https://signed.example/profiles/301.png");

        // when
        GetRunningWaitingResult result = handler.handle(new GetRunningWaitingQuery(USER_A, ROOM_ID));

        // then
        assertThat(result.runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(result.scheduledStartAt()).isEqualTo(START_AT);
        assertThat(result.targetDistanceMeters()).isEqualTo(5000);
        assertThat(result.players()).containsExactly(
                new GetRunningWaitingResult.Player(USER_A, "완두콩", "https://signed.example/profiles/301.png"),
                new GetRunningWaitingResult.Player(USER_B, "상대", null));
    }

    @Test
    @DisplayName("이미 시작한 방도 받는다 — 앱이 이어서 RUNNING_START를 보낸다")
    void acceptsStartedRoom() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                RunningRoomStatus.STARTED,
                joined(301, USER_A, "완두콩", null))));

        // when
        GetRunningWaitingResult result = handler.handle(new GetRunningWaitingQuery(USER_A, ROOM_ID));

        // then
        assertThat(result.players()).extracting(GetRunningWaitingResult.Player::userId).containsExactly(USER_A);
    }

    @Test
    @DisplayName("확정이 아직 닿지 않은 방이면 RUNNING_SESSION_UNAVAILABLE이다 — 앱이 다시 보낸다")
    void unknownRoom() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.empty());

        // when & then
        assertThatThrownBy(() -> handler.handle(new GetRunningWaitingQuery(USER_A, ROOM_ID)))
                .isInstanceOf(RunningSessionUnavailableException.class);
    }

    @Test
    @DisplayName("참가자가 아니면 NOT_ROOM_PLAYER다")
    void notPlayer() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                RunningRoomStatus.MATCHED,
                joined(302, USER_B, "상대", null))));

        // when & then
        assertThatThrownBy(() -> handler.handle(new GetRunningWaitingQuery(USER_A, ROOM_ID)))
                .isInstanceOf(NotRoomPlayerException.class);
    }

    @Test
    @DisplayName("확정 뒤 나간 사람은 돌아오지 못한다 — 참가가 끝나 NOT_ROOM_PLAYER다")
    void leftPlayer() {
        // given
        PlayerDraft left = ended(301, USER_A);
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                RunningRoomStatus.MATCHED, left, joined(302, USER_B, "상대", null))));

        // when & then
        assertThatThrownBy(() -> handler.handle(new GetRunningWaitingQuery(USER_A, ROOM_ID)))
                .isInstanceOf(NotRoomPlayerException.class);
    }

    @ParameterizedTest
    @EnumSource(value = RunningRoomStatus.class, names = {"FINISHED", "CANCELLED"})
    @DisplayName("끝난 방이면 INVALID_ROOM_STATE다")
    void closedRoom(RunningRoomStatus status) {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                status, joined(301, USER_A, "완두콩", null))));

        // when & then
        assertThatThrownBy(() -> handler.handle(new GetRunningWaitingQuery(USER_A, ROOM_ID)))
                .isInstanceOf(RunningNotWaitableException.class);
    }

    private static PlayerDraft joined(long id, UUID userId, String nickname, String profileImageKey) {
        return new PlayerDraft(id, userId, RunningPlayerStatus.JOINED, nickname, profileImageKey,
                new BigDecimal("68.5"), null, null, null);
    }

    // 참가가 끝나면 프로필 · 몸무게 사본을 비운다
    private static PlayerDraft ended(long id, UUID userId) {
        return new PlayerDraft(id, userId, RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null, null,
                RunningPlayerEndReason.LEFT_AFTER_CONFIRM, null, START_AT.minusMinutes(1));
    }

    private static RunningRoom room(RunningRoomStatus status, PlayerDraft... players) {
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.MATCH)
                .status(status)
                .startAt(START_AT)
                .matchingClosedAt(START_AT.minusMinutes(10))
                .forceFinishAt(START_AT.plusHours(6))
                // 닫힌 시각은 끝난 상태와 짝이다
                .closeAt(status.isTerminal() ? START_AT.plusHours(1) : null)
                .targetDistance(5000)
                .currentPlayerCount(players.length)
                .maxPlayerCount(4)
                .leaveCooldownSeconds(1200)
                .earlyFinishCooldownSeconds(1200)
                .players(List.of(players))
                .build();
    }
}
