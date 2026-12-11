package com.runiverse.running_session.unit_test.running.application;

import com.runiverse.running_session.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_session.application.running.command.changeprofile.ChangePlayerProfileCommand;
import com.runiverse.running_session.application.running.command.changeprofile.ChangePlayerProfileHandler;
import com.runiverse.running_session.application.running.port.out.LoadRoomsOfActivePlayerPort;
import com.runiverse.running_session.application.running.port.out.UpdatePlayerProfilePort;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.vo.PlayerProfile;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.RunningRoom.ConfirmedPlayer;
import com.runiverse.running_session.domain.running.room.vo.Cooldowns;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("프로필 사본 반영 핸들러 단위 테스트")
class ChangePlayerProfileHandlerTest {

    private static final String TOPIC = "test.user.changed";
    private static final String EVENT_ID = "01a1ee0f-4fee-7741-a7b1-7eeb86bb369f";
    private static final String PAYLOAD = "{\"user_id\":\"01a1e874-91e8-73b4-9680-d7f377cbd009\"}";
    private static final UUID USER_A = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final UUID USER_B = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f36");
    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 2, 20, 0);

    @Mock
    private RecordInboxEventPort recordInboxEventPort;
    @Mock
    private LoadRoomsOfActivePlayerPort loadRoomsOfActivePlayerPort;
    @Mock
    private UpdatePlayerProfilePort updatePlayerProfilePort;

    @InjectMocks
    private ChangePlayerProfileHandler handler;

    @Test
    @DisplayName("진행 중 참가가 있으면 그 참가자의 프로필 사본만 바꿔 저장한다")
    void changesActivePlayerProfile() {
        // given
        RunningRoom room = room();
        givenFirstEvent();
        given(loadRoomsOfActivePlayerPort.loadForUpdate(new UserId(USER_A))).willReturn(List.of(room));

        // when
        handler.handle(command(false, "새닉네임", "profile/a.png"));

        // then
        ArgumentCaptor<RoomPlayer> updated = ArgumentCaptor.forClass(RoomPlayer.class);
        verify(updatePlayerProfilePort).updateProfile(updated.capture());
        assertThat(updated.getValue().getRunningPlayerId().value()).isEqualTo(301L);
        assertThat(updated.getValue().getProfile()).contains(new PlayerProfile("새닉네임", "profile/a.png"));
        assertThat(room.activePlayerOf(new UserId(USER_B)).orElseThrow().getProfile())
                .contains(new PlayerProfile("상대", null));
    }

    @Test
    @DisplayName("진행 중 참가가 없으면 아무것도 저장하지 않는다")
    void noActivePlayer() {
        // given
        givenFirstEvent();
        given(loadRoomsOfActivePlayerPort.loadForUpdate(new UserId(USER_A))).willReturn(List.of());

        // when
        handler.handle(command(false, "새닉네임", null));

        // then
        verify(updatePlayerProfilePort, never()).updateProfile(any());
    }

    @Test
    @DisplayName("탈퇴 끝이면 기록만 하고 방을 읽지 않는다 — 소켓 닫기는 M3")
    void deletedUserOnlyRecorded() {
        // given
        givenFirstEvent();

        // when
        handler.handle(command(true, null, null));

        // then
        verifyNoInteractions(loadRoomsOfActivePlayerPort, updatePlayerProfilePort);
    }

    @Test
    @DisplayName("이미 처리한 이벤트면 아무것도 하지 않는다")
    void skipsDuplicateEvent() {
        // given
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, USER_A.toString(), PAYLOAD)).willReturn(false);

        // when
        handler.handle(command(false, "새닉네임", null));

        // then
        verifyNoInteractions(loadRoomsOfActivePlayerPort, updatePlayerProfilePort);
    }

    private void givenFirstEvent() {
        given(recordInboxEventPort.recordIfAbsent(TOPIC, EVENT_ID, USER_A.toString(), PAYLOAD)).willReturn(true);
    }

    private static ChangePlayerProfileCommand command(boolean deleted, String nickname, String profileImageKey) {
        return new ChangePlayerProfileCommand(TOPIC, EVENT_ID, USER_A, deleted, nickname, profileImageKey, PAYLOAD);
    }

    private static RunningRoom room() {
        return RunningRoom.confirm(125L, RunningRoomType.MATCH, START_AT, START_AT.minusMinutes(10),
                START_AT.plusHours(6), 5000, 4, new Cooldowns(1200, 1200),
                List.of(new ConfirmedPlayer(301L, USER_A, "완두콩", null, new BigDecimal("65.5")),
                        new ConfirmedPlayer(302L, USER_B, "상대", null, new BigDecimal("70.0"))));
    }
}
