package com.runiverse.running_service.unit_test.running.application;

import com.runiverse.running_service.application.common.port.out.LoadPlayerProfilesPort;
import com.runiverse.running_service.application.common.port.out.PlayerProfile;
import com.runiverse.running_service.application.match.common.InviteProperties;
import com.runiverse.running_service.application.match.common.MatchProperties;
import com.runiverse.running_service.application.running.common.RoomConfirmedPublisher;
import com.runiverse.running_service.application.running.common.RunningFinishProperties;
import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.runiverse.running_service.application.running.port.out.LoadUserWeightPort;
import com.runiverse.running_service.application.running.port.out.PublishRoomConfirmedPort;
import com.runiverse.running_service.application.running.port.out.RoomConfirmed;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.engine.vo.RunningEngine;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.RunningRoom.SessionDraft;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("방 확정 아웃박스 조립기 단위 테스트")
class RoomConfirmedPublisherTest {

    private static final long ROOM_ID = 125L;
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 5, 19, 0);
    private static final UUID ALICE = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");
    private static final UUID BOB = UUID.fromString("01a0f2d4-6180-7000-8000-446655440016");
    private static final UUID CAROL = UUID.fromString("01a0f2d4-6180-7000-8000-446655440017");

    // 오프셋 · 쿨다운은 일부러 서로 다른 값으로 둔다 — 어느 설정을 읽었는지 결과로 갈린다
    private static final MatchProperties MATCH_PROPERTIES = new MatchProperties(
            Duration.ofMinutes(10), Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofHours(6),
            10, Duration.ofMinutes(20),
            LocalTime.of(18, 0), LocalTime.of(22, 0), Duration.ofMinutes(60), List.of(3_000, 5_000, 10_000));
    private static final InviteProperties INVITE_PROPERTIES = new InviteProperties(
            Duration.ofMinutes(10), Duration.ofMinutes(1), 1_000, 42_195, 5);
    private static final RunningFinishProperties RUNNING_FINISH_PROPERTIES = new RunningFinishProperties(
            0.8, 10, 100, 60, 3.0, Duration.ofMinutes(30));

    @Mock
    private LoadRunningEnginePort loadRunningEnginePort;

    @Mock
    private LoadUserWeightPort loadUserWeightPort;

    @Mock
    private LoadPlayerProfilesPort loadPlayerProfilesPort;

    @Mock
    private PublishRoomConfirmedPort publishRoomConfirmedPort;

    private RoomConfirmedPublisher publisher;

    @BeforeEach
    void setUp() {
        publisher = new RoomConfirmedPublisher(loadRunningEnginePort, loadUserWeightPort, loadPlayerProfilesPort,
                publishRoomConfirmedPort, MATCH_PROPERTIES, INVITE_PROPERTIES, RUNNING_FINISH_PROPERTIES);
    }

    @Test
    @DisplayName("스위치가 LEGACY면 아무것도 읽지도 쓰지도 않는다")
    void skipsWhenLegacy() {
        // given -> 운영 기본값이다. 세션이 나중에 켜져도 쌓인 확정을 소비할 일이 없어야 한다
        given(loadRunningEnginePort.load()).willReturn(RunningEngine.LEGACY);

        // when
        publisher.publishIfSession(matchRoom(RunningRoomType.MATCH, session(ALICE, 301L, true)));

        // then
        verifyNoInteractions(loadUserWeightPort, loadPlayerProfilesPort, publishRoomConfirmedPort);
    }

    @Test
    @DisplayName("매칭 방은 시작 10분 전 마감 · 6시간 뒤 강제 종료 · 두 쿨다운을 싣는다")
    void publishesMatchRoom() {
        // given
        givenSession();
        givenPlayer(ALICE, "완두콩", "profiles/a.jpg", new BigDecimal("68.5"));

        // when
        publisher.publishIfSession(matchRoom(RunningRoomType.MATCH, session(ALICE, 301L, true)));

        // then
        RoomConfirmed confirmed = published();
        assertThat(confirmed.runningRoomId()).isEqualTo(new RunningRoomId(ROOM_ID));
        assertThat(confirmed.roomType()).isEqualTo(RunningRoomType.MATCH);
        assertThat(confirmed.startAt()).isEqualTo(START_AT);
        assertThat(confirmed.matchingClosedAt()).isEqualTo(START_AT.minusMinutes(10));
        assertThat(confirmed.forceFinishAt()).isEqualTo(START_AT.plusHours(6));
        assertThat(confirmed.targetDistanceMeters()).isEqualTo(5_000);
        assertThat(confirmed.maxPlayerCount()).isEqualTo(4);
        assertThat(confirmed.leaveCooldown()).isEqualTo(Duration.ofMinutes(20));
        assertThat(confirmed.earlyFinishCooldown()).isEqualTo(Duration.ofMinutes(30));
        assertThat(confirmed.players()).containsExactly(new RoomConfirmed.Player(
                new UserId(ALICE), new RunningPlayerId(301L), new BigDecimal("68.5"), "완두콩", "profiles/a.jpg"));
    }

    @Test
    @DisplayName("초대 방의 마감은 초대 오프셋(1분)으로 계산한다")
    void usesInviteCloseOffset() {
        // given
        givenSession();
        givenPlayer(ALICE, "완두콩", null, new BigDecimal("68.5"));

        // when
        publisher.publishIfSession(matchRoom(RunningRoomType.INVITE, session(ALICE, 301L, true)));

        // then
        RoomConfirmed confirmed = published();
        assertThat(confirmed.matchingClosedAt()).isEqualTo(START_AT.minusMinutes(1));
        assertThat(confirmed.forceFinishAt()).isEqualTo(START_AT.plusHours(6));
    }

    @Test
    @DisplayName("혼자 달리기는 마감 · 강제 종료 · 목표 거리가 null이고 최대 인원은 1이다")
    void publishesSoloRoomWithNulls() {
        // given
        givenSession();
        givenPlayer(ALICE, "완두콩", null, new BigDecimal("68.5"));
        RunningRoom solo = RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(RunningRoomType.SOLO)
                .startAt(START_AT)
                .avgPace(330)
                .currentPlayerCount(1)
                .maxPlayerCount(1)
                .sessions(List.of(session(ALICE, 301L, true)))
                .build();

        // when
        publisher.publishIfSession(solo);

        // then
        RoomConfirmed confirmed = published();
        assertThat(confirmed.roomType()).isEqualTo(RunningRoomType.SOLO);
        assertThat(confirmed.matchingClosedAt()).isNull();
        assertThat(confirmed.forceFinishAt()).isNull();
        assertThat(confirmed.targetDistanceMeters()).isNull();
        assertThat(confirmed.maxPlayerCount()).isEqualTo(1);
        assertThat(confirmed.players()).hasSize(1);
    }

    @Test
    @DisplayName("확정 순간 방에 남은 사람(connected)만 싣는다")
    void includesOnlyConnectedPlayers() {
        // given -> BOB은 마감 전에 나갔다. 세션 행은 남아도 확정 인원이 아니다
        givenSession();
        givenPlayer(ALICE, "완두콩", null, new BigDecimal("68.5"));

        // when
        publisher.publishIfSession(matchRoom(RunningRoomType.MATCH,
                session(ALICE, 301L, true), session(BOB, 302L, false)));

        // then
        assertThat(published().players()).extracting(RoomConfirmed.Player::userId)
                .containsExactly(new UserId(ALICE));
        verify(loadUserWeightPort, never()).loadWeightKg(new UserId(BOB));
    }

    @Test
    @DisplayName("몸무게나 프로필을 못 읽은 사람은 빼고 나머지로 보낸다")
    void excludesPlayersWithMissingData() {
        // given -> 확정 자체를 실패시키면 방이 MATCHING에 묶인다. 빼고 보내고 ERROR로 남긴다
        givenSession();
        given(loadPlayerProfilesPort.loadProfiles(any())).willReturn(Map.of(
                ALICE, new PlayerProfile(ALICE, "완두콩", null, null),
                CAROL, new PlayerProfile(CAROL, "강낭콩", null, null)));   // BOB은 프로필 없음
        given(loadUserWeightPort.loadWeightKg(new UserId(ALICE))).willReturn(Optional.of(new BigDecimal("68.5")));
        given(loadUserWeightPort.loadWeightKg(new UserId(BOB))).willReturn(Optional.of(new BigDecimal("70.0")));
        given(loadUserWeightPort.loadWeightKg(new UserId(CAROL))).willReturn(Optional.empty());   // 몸무게 없음

        // when
        publisher.publishIfSession(matchRoom(RunningRoomType.MATCH,
                session(ALICE, 301L, true), session(BOB, 302L, true), session(CAROL, 303L, true)));

        // then
        assertThat(published().players()).extracting(RoomConfirmed.Player::userId)
                .containsExactly(new UserId(ALICE));
    }

    @Test
    @DisplayName("실을 사람이 하나도 없으면 쓰지 않는다")
    void skipsWhenNoPlayerLeft() {
        // given -> 빈 players는 계약 위반이다(세션이 받으면 보관 후 건너뛴다)
        given(loadPlayerProfilesPort.loadProfiles(any())).willReturn(Map.of());
        given(loadUserWeightPort.loadWeightKg(new UserId(ALICE))).willReturn(Optional.of(new BigDecimal("68.5")));

        // when
        boolean published = publisher.publish(matchRoom(RunningRoomType.MATCH, session(ALICE, 301L, true)));

        // then -> 부르는 쪽이 메인 예약을 남길지 이 답으로 정한다(D-135)
        assertThat(published).isFalse();
        verifyNoInteractions(publishRoomConfirmedPort);
    }

    @Test
    @DisplayName("스위치를 이미 본 쪽이 부르는 publish는 스위치를 다시 읽지 않는다 — 모집 마감이 한 번 읽은 값을 쓴다(D-99)")
    void publishDoesNotReadSwitch() {
        // given
        givenPlayer(ALICE, "완두콩", "profiles/a.jpg", new BigDecimal("68.5"));

        // when
        boolean published = publisher.publish(matchRoom(RunningRoomType.MATCH, session(ALICE, 301L, true)));

        // then
        assertThat(published).isTrue();
        assertThat(published().runningRoomId()).isEqualTo(new RunningRoomId(ROOM_ID));
        verifyNoInteractions(loadRunningEnginePort);
    }

    private void givenSession() {
        given(loadRunningEnginePort.load()).willReturn(RunningEngine.SESSION);
    }

    private void givenPlayer(UUID userId, String nickname, String profileImageKey, BigDecimal weightKg) {
        given(loadPlayerProfilesPort.loadProfiles(any()))
                .willReturn(Map.of(userId, new PlayerProfile(userId, nickname, profileImageKey, null)));
        given(loadUserWeightPort.loadWeightKg(new UserId(userId))).willReturn(Optional.of(weightKg));
    }

    private RoomConfirmed published() {
        ArgumentCaptor<RoomConfirmed> captor = ArgumentCaptor.forClass(RoomConfirmed.class);
        verify(publishRoomConfirmedPort).publishConfirmed(captor.capture());
        return captor.getValue();
    }

    private static SessionDraft session(UUID userId, long runningPlayerId, boolean connected) {
        return new SessionDraft(new UserId(userId), new RunningPlayerId(runningPlayerId), connected ? 0 : 1, connected);
    }

    // 모집 마감 직후의 방 — 확정된 상태(MATCHED)로 넘어온다
    private static RunningRoom matchRoom(RunningRoomType type, SessionDraft... sessions) {
        int current = (int) Arrays.stream(sessions).filter(SessionDraft::connected).count();
        return RunningRoom.builder()
                .runningRoomId(ROOM_ID)
                .type(type)
                .status(RunningRoomStatus.MATCHED)
                .startAt(START_AT)
                .targetDistance(5_000)
                .avgPace(330)
                .currentPlayerCount(current)
                .maxPlayerCount(4)
                .sessions(List.of(sessions))
                .build();
    }
}
