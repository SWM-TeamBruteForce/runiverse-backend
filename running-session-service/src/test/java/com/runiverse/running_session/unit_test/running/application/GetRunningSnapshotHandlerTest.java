package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.running.command.combo.RunningComboReader;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.port.out.GenerateViewUrlPort;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.LoadLiveRunningStatusPort;
import com.runiverse.running_session.application.running.port.out.LoadRunningDistancePort;
import com.runiverse.running_session.application.running.port.out.LoadRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.RunningComboPeer;
import com.runiverse.running_session.application.running.port.out.RunningDistance;
import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotHandler;
import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotQuery;
import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotResult;
import com.runiverse.running_session.domain.common.vo.UserId;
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
import org.mockito.InjectMocks;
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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 스냅샷 핸들러 단위 테스트")
class GetRunningSnapshotHandlerTest {

    private static final long ROOM_ID = 125L;
    private static final UUID USER_A = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UUID USER_B = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f36");
    private static final UUID USER_C = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f37");
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 8, 20, 0);

    @Mock
    private LoadRunningRoomPort loadRunningRoomPort;
    @Mock
    private LoadLiveRunningStatusPort loadLiveRunningStatusPort;
    @Mock
    private GenerateViewUrlPort generateViewUrlPort;
    @Mock
    private LoadRunningDistancePort loadRunningDistancePort;
    @Mock
    private RunningComboReader runningComboReader;

    @InjectMocks
    private GetRunningSnapshotHandler handler;

    @Test
    @DisplayName("방 시작 시각 · 목표와 끝나지 않은 참가자를 싣는다 — 화면 상태는 세션 Redis 값(없으면 DISCONNECTED), 거리 · 페이스는 누적 거리, 사진은 key가 있을 때만 서명 주소")
    void buildsSnapshotFromRoom() {
        // given -> C는 이미 나가 참가가 끝났다
        PlayerDraft left = new PlayerDraft(303L, USER_C, RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null, null,
                RunningPlayerEndReason.LEFT_AFTER_CONFIRM, null, START_AT.minusMinutes(1));
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                active(301, USER_A, RunningPlayerStatus.RUNNING, "완두콩"),
                withoutPhoto(active(302, USER_B, RunningPlayerStatus.JOINED, "상대")),
                left)));
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_A))).willReturn(Optional.of(LiveRunningStatus.RUNNING));
        given(generateViewUrlPort.generate("profiles/301.png")).willReturn("https://signed.example/profiles/301.png");
        // B는 한 번도 붙지 않아 상태가 없다 — 시작 시각에 앱을 안 켠 매칭 참가자
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_B))).willReturn(Optional.empty());
        given(loadRunningDistancePort.loadDistance(ROOM_ID, new UserId(USER_A)))
                .willReturn(new RunningDistance(1234.6, 41, 2, 37.5, 127.0, 330, null, null));
        // B는 좌표를 보내지 않았다
        given(loadRunningDistancePort.loadDistance(ROOM_ID, new UserId(USER_B))).willReturn(RunningDistance.empty());

        // when
        GetRunningSnapshotResult snapshot = handler.handle(new GetRunningSnapshotQuery(USER_A, ROOM_ID));

        // then
        assertThat(snapshot.runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(snapshot.startedAt()).isEqualTo(START_AT);
        assertThat(snapshot.targetDistanceMeters()).isEqualTo(5000);
        assertThat(snapshot.players()).containsExactly(
                new GetRunningSnapshotResult.Player(USER_A, "완두콩", "https://signed.example/profiles/301.png", 1235, 330,
                        LiveRunningStatus.RUNNING),
                new GetRunningSnapshotResult.Player(USER_B, "상대", null, 0, null, LiveRunningStatus.DISCONNECTED));
        // 본인 거리는 이어 쓸 번호를 구할 때 읽은 값을 다시 쓴다
        verify(loadRunningDistancePort, times(1)).loadDistance(ROOM_ID, new UserId(USER_A));
    }

    @Test
    @DisplayName("이어 쓸 번호는 본인의 마지막 순번 + 1, 일시정지 구간은 본인의 마지막 구간이다")
    void continuesFromRequesterDistance() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                active(301, USER_A, RunningPlayerStatus.RUNNING, "완두콩"),
                active(302, USER_B, RunningPlayerStatus.RUNNING, "상대"))));
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_A))).willReturn(Optional.of(LiveRunningStatus.RUNNING));
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_B))).willReturn(Optional.of(LiveRunningStatus.RUNNING));
        given(loadRunningDistancePort.loadDistance(ROOM_ID, new UserId(USER_A)))
                .willReturn(new RunningDistance(500.0, 41, 2, 37.5, 127.0, null, null, null));
        // 상대 값은 번호에 섞이지 않는다
        given(loadRunningDistancePort.loadDistance(ROOM_ID, new UserId(USER_B)))
                .willReturn(new RunningDistance(900.0, 99, 5, 37.5, 127.0, 300, null, null));

        // when
        GetRunningSnapshotResult snapshot = handler.handle(new GetRunningSnapshotQuery(USER_A, ROOM_ID));

        // then
        assertThat(snapshot.nextSequence()).isEqualTo(42L);
        assertThat(snapshot.pauseSegment()).isEqualTo(2);
    }

    @Test
    @DisplayName("받은 좌표가 없으면 첫 진입 값(번호 0 · 구간 0)이고, 살아 있는 콤보가 없으면 콤보 상대도 비어 있다")
    void emptyProgressBeforeLocations() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                active(301, USER_A, RunningPlayerStatus.RUNNING, "완두콩"))));
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_A))).willReturn(Optional.of(LiveRunningStatus.RUNNING));
        given(loadRunningDistancePort.loadDistance(ROOM_ID, new UserId(USER_A))).willReturn(RunningDistance.empty());

        // when
        GetRunningSnapshotResult snapshot = handler.handle(new GetRunningSnapshotQuery(USER_A, ROOM_ID));

        // then
        assertThat(snapshot.nextSequence()).isZero();
        assertThat(snapshot.pauseSegment()).isZero();
        assertThat(snapshot.comboPeers()).isEmpty();
    }

    @Test
    @DisplayName("콤보 상대는 요청자 기준으로 읽고, 끝난 참가자와의 콤보는 싣지 않는다")
    void loadsComboPeersOfActivePlayers() {
        // given -> C는 이미 나갔지만 그와의 콤보는 상대의 다음 배치가 끊을 때까지 남아 있다
        PlayerDraft left = new PlayerDraft(303L, USER_C, RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null, null,
                RunningPlayerEndReason.LEFT_AFTER_CONFIRM, null, START_AT.minusMinutes(1));
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.of(room(
                active(301, USER_A, RunningPlayerStatus.RUNNING, "완두콩"),
                active(302, USER_B, RunningPlayerStatus.RUNNING, "상대"),
                left)));
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_A))).willReturn(Optional.of(LiveRunningStatus.RUNNING));
        given(loadLiveRunningStatusPort.load(ROOM_ID, new UserId(USER_B))).willReturn(Optional.of(LiveRunningStatus.RUNNING));
        given(loadRunningDistancePort.loadDistance(ROOM_ID, new UserId(USER_A))).willReturn(RunningDistance.empty());
        given(loadRunningDistancePort.loadDistance(ROOM_ID, new UserId(USER_B))).willReturn(RunningDistance.empty());
        given(runningComboReader.read(ROOM_ID, new UserId(USER_A))).willReturn(List.of(
                new RunningComboPeer(USER_B, -12, 3, 5),
                new RunningComboPeer(USER_C, 4, 1, 1)));

        // when
        GetRunningSnapshotResult snapshot = handler.handle(new GetRunningSnapshotQuery(USER_A, ROOM_ID));

        // then
        assertThat(snapshot.comboPeers()).containsExactly(new GetRunningSnapshotResult.ComboPeer(USER_B, -12, 3, 5));
    }

    @Test
    @DisplayName("방이 없으면 RUNNING_SESSION_UNAVAILABLE이다")
    void unknownRoom() {
        // given
        given(loadRunningRoomPort.loadById(new RunningRoomId(ROOM_ID))).willReturn(Optional.empty());

        // when & then
        assertThatThrownBy(() -> handler.handle(new GetRunningSnapshotQuery(USER_A, ROOM_ID)))
                .isInstanceOf(RunningSessionUnavailableException.class);
    }

    private static PlayerDraft withoutPhoto(PlayerDraft draft) {
        return new PlayerDraft(draft.runningPlayerId(), draft.userId(), draft.status(), draft.nickname(), null,
                draft.weightKg(), draft.endReason(), draft.cooldownUntil(), draft.deletedAt());
    }

    private static PlayerDraft active(long id, UUID userId, RunningPlayerStatus status, String nickname) {
        return new PlayerDraft(id, userId, status, nickname, "profiles/" + id + ".png", new BigDecimal("68.5"),
                null, null, null);
    }

    private static RunningRoom room(PlayerDraft... players) {
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.MATCH)
                .status(RunningRoomStatus.STARTED)
                .startAt(START_AT)
                .matchingClosedAt(START_AT.minusMinutes(10))
                .forceFinishAt(START_AT.plusHours(6))
                .targetDistance(5000)
                .currentPlayerCount(2)
                .maxPlayerCount(4)
                .leaveCooldownSeconds(1200)
                .earlyFinishCooldownSeconds(1200)
                .players(List.of(players))
                .build();
    }
}
