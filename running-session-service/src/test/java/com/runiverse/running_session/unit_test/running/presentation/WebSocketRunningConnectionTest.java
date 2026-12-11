package com.runiverse.running_session.unit_test.running.presentation;

import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.RunningComboPeer;
import com.runiverse.running_session.application.running.port.out.RunningProgress;
import com.runiverse.running_session.application.running.port.out.RunningReadyNotice;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;
import com.runiverse.running_session.presentation.running.websocket.WebSocketRunningConnection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.SessionLimitExceededException;

import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("러닝 WebSocket 연결 단위 테스트")
class WebSocketRunningConnectionTest {

    private static final JsonMapper JSON_MAPPER = JsonMapper.builder().build();
    private static final Instant REGISTERED_AT = Instant.parse("2026-12-08T10:00:00Z");

    @Mock
    private WebSocketSession session;

    @Test
    @DisplayName("id는 소켓 id이고 등록 시각을 그대로 돌려준다")
    void exposesIdAndRegisteredAt() {
        // given
        given(session.getId()).willReturn("session-1");
        WebSocketRunningConnection connection = new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT);

        // when & then
        assertThat(connection.id()).isEqualTo("session-1");
        assertThat(connection.registeredAt()).isEqualTo(REGISTERED_AT);
    }

    @Test
    @DisplayName("밀려나면 4001로 닫는다 — 앱은 이 코드면 다시 붙지 않는다")
    void closesWith4001() throws Exception {
        // when
        new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT).closeSuperseded();

        // then
        ArgumentCaptor<CloseStatus> status = ArgumentCaptor.forClass(CloseStatus.class);
        verify(session).close(status.capture());
        assertThat(status.getValue().getCode()).isEqualTo(4001);
    }

    @Test
    @DisplayName("탈퇴면 정상 종료(1000)로 닫는다 — 메인과 같다")
    void closesNormallyOnAccountDeletion() throws Exception {
        // when
        new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT).closeForAccountDeletion();

        // then
        verify(session).close(CloseStatus.NORMAL);
    }

    @Test
    @DisplayName("탈퇴 닫기가 소켓 오류로 실패해도 던지지 않는다 — 다른 메시지 처리가 멈추면 안 된다")
    void swallowsAccountDeletionCloseFailure() throws Exception {
        // given
        given(session.getId()).willReturn("session-1");
        willThrow(new IOException("broken pipe")).given(session).close(any(CloseStatus.class));

        // when & then
        assertThatCode(() -> new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT)
                .closeForAccountDeletion()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("닫기가 소켓 오류로 실패해도 던지지 않는다 — 갈아타기 처리가 멈추면 안 된다")
    void swallowsCloseFailure() throws Exception {
        // given
        given(session.getId()).willReturn("session-1");
        willThrow(new IOException("broken pipe")).given(session).close(any(CloseStatus.class));

        // when & then
        assertThatCode(() -> new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT).closeSuperseded())
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("진행은 RUNNING_PROGRESS_UPDATED로 보낸다 — 상태는 이름으로 싣는다")
    void sendsProgress() throws Exception {
        // given
        UUID userId = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");

        // when
        new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT)
                .sendProgress(new RunningProgress(userId, 0, 5000, null, LiveRunningStatus.DISCONNECTED));

        // then
        ArgumentCaptor<TextMessage> sent = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(sent.capture());
        assertThat(JSON_MAPPER.readTree(sent.getValue().getPayload()).toString()).isEqualTo(
                "{\"event\":\"RUNNING_PROGRESS_UPDATED\",\"data\":{\"userId\":\"" + userId
                        + "\",\"distanceMeters\":0,\"targetDistanceMeters\":5000,"
                        + "\"currentPaceSecondsPerKm\":null,\"status\":\"DISCONNECTED\"}}");
    }

    @Test
    @DisplayName("콤보는 RUNNING_COMBO_UPDATED로 보낸다 — 빈 목록도 그대로 보내 앱이 화면을 비운다")
    void sendsCombo() throws Exception {
        // given
        UUID peer = UUID.fromString("01a1ee0f-4fee-7d58-a7b2-925ef4d37f36");
        WebSocketRunningConnection connection = new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT);

        // when
        connection.sendCombo(List.of(new RunningComboPeer(peer, -12, 3, 5)));
        connection.sendCombo(List.of());

        // then
        ArgumentCaptor<TextMessage> sent = ArgumentCaptor.forClass(TextMessage.class);
        verify(session, times(2)).sendMessage(sent.capture());
        assertThat(sent.getAllValues()).extracting(message -> JSON_MAPPER.readTree(message.getPayload()).toString())
                .containsExactly(
                        "{\"event\":\"RUNNING_COMBO_UPDATED\",\"data\":{\"peers\":[{\"userId\":\"" + peer
                                + "\",\"gapMeters\":-12,\"comboCount\":3,\"maxComboCount\":5}]}}",
                        "{\"event\":\"RUNNING_COMBO_UPDATED\",\"data\":{\"peers\":[]}}");
    }

    @Test
    @DisplayName("곧 시작 통지는 RUNNING_READY로 보낸다 — 매칭 SSE와 같은 data다")
    void sendsReady() throws Exception {
        // given
        WebSocketRunningConnection connection = new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT);

        // when
        connection.sendReady(new RunningReadyNotice(125L, LocalDateTime.of(2026, 12, 9, 19, 0), 9_850));

        // then
        ArgumentCaptor<TextMessage> sent = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(sent.capture());
        assertThat(JSON_MAPPER.readTree(sent.getValue().getPayload()).toString())
                .isEqualTo("{\"event\":\"RUNNING_READY\",\"data\":{\"runningRoomId\":125,"
                        + "\"scheduledStartAt\":\"2026-12-09T19:00:00\",\"startsInMs\":9850}}");
    }

    @Test
    @DisplayName("대기 멤버 변화는 RUNNING_MEMBERS_UPDATED로 보낸다 — data는 RUNNING_WAITING과 같은 모양이다")
    void sendsMembers() throws Exception {
        // given
        WebSocketRunningConnection connection = new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT);
        UUID userId = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");

        // when
        connection.sendMembers(new GetRunningWaitingResult(125L, LocalDateTime.of(2026, 12, 9, 19, 0), 5000,
                List.of(new GetRunningWaitingResult.Player(userId, "완두콩", null))));

        // then
        ArgumentCaptor<TextMessage> sent = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(sent.capture());
        assertThat(JSON_MAPPER.readTree(sent.getValue().getPayload()).toString())
                .isEqualTo("{\"event\":\"RUNNING_MEMBERS_UPDATED\",\"data\":{\"runningRoomId\":125,"
                        + "\"scheduledStartAt\":\"2026-12-09T19:00:00\",\"targetDistanceMeters\":5000,"
                        + "\"players\":[{\"userId\":\"" + userId + "\",\"nickname\":\"완두콩\",\"profileImageUrl\":null}]}}");
    }

    @Test
    @DisplayName("대기 멤버 변화가 소켓 오류로 실패해도 던지지 않는다 — 다음 ack에서 목록을 다시 받는다")
    void swallowsMembersSendFailure() throws Exception {
        // given
        WebSocketRunningConnection connection = new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT);
        willThrow(new IOException("broken pipe")).given(session).sendMessage(any());

        // when & then
        assertThatCode(() -> connection.sendMembers(
                new GetRunningWaitingResult(125L, LocalDateTime.of(2026, 12, 9, 19, 0), null, List.of())))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("곧 시작 통지가 소켓 오류로 실패해도 던지지 않는다 — 앱은 시작 시각에 스스로 시작한다")
    void swallowsReadySendFailure() throws Exception {
        // given
        WebSocketRunningConnection connection = new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT);
        willThrow(new IOException("broken pipe")).given(session).sendMessage(any());

        // when & then
        assertThatCode(() -> connection.sendReady(
                new RunningReadyNotice(125L, LocalDateTime.of(2026, 12, 9, 19, 0), 0)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("콤보 보내기가 소켓 오류로 실패해도 던지지 않는다 — 나머지 참가자의 알림이 멈추면 안 된다")
    void swallowsComboSendFailure() throws Exception {
        // given
        given(session.getId()).willReturn("session-1");
        willThrow(new IOException("broken pipe")).given(session).sendMessage(any());

        // when & then
        assertThatCode(() -> new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT)
                .sendCombo(List.of())).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("보내기 한도를 넘기면 그 상태로 닫아 앱이 다시 붙게 한다")
    void closesWhenSendLimitExceeded() throws Exception {
        // given
        CloseStatus limit = CloseStatus.SESSION_NOT_RELIABLE;
        given(session.getId()).willReturn("session-1");
        willThrow(new SessionLimitExceededException("full", limit)).given(session).sendMessage(any());

        // when
        new WebSocketRunningConnection(session, JSON_MAPPER, REGISTERED_AT).sendProgress(new RunningProgress(
                UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009"), 0, null, null, LiveRunningStatus.RUNNING));

        // then
        verify(session).close(limit);
    }
}
