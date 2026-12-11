package com.runiverse.running_session.unit_test.running.presentation;

import com.runiverse.running_session.application.running.port.in.LeaveRunningRoomUsecase;
import com.runiverse.running_session.application.running.exception.RunningLeaveUnavailableException;
import com.runiverse.running_session.application.running.command.leave.LeaveRunningRoomCommand;
import com.runiverse.running_session.application.running.command.combo.StartRunningComboCommand;
import com.runiverse.running_session.application.running.command.finish.FinishRunningCommand;
import com.runiverse.running_session.application.running.common.GoalCheck;
import com.runiverse.running_session.application.running.command.location.UpdateRunningLocationCommand;
import com.runiverse.running_session.application.running.command.location.UpdateRunningLocationResult;
import com.runiverse.running_session.application.running.command.session.RegisterRunningSessionCommand;
import com.runiverse.running_session.application.running.command.session.RemoveRunningSessionCommand;
import com.runiverse.running_session.application.running.command.start.StartRunningCommand;
import com.runiverse.running_session.application.running.command.start.StartRunningResult;
import com.runiverse.running_session.application.running.command.status.ChangeLiveRunningStatusCommand;
import com.runiverse.running_session.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_session.application.running.exception.RunningFinishInProgressException;
import com.runiverse.running_session.application.running.exception.PauseSegmentDecreasedException;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.exception.RunningTrackUnavailableException;
import com.runiverse.running_session.application.running.port.in.ChangeLiveRunningStatusUsecase;
import com.runiverse.running_session.application.running.port.in.FinishRunningUsecase;
import com.runiverse.running_session.application.running.port.in.GetRunningSnapshotUsecase;
import com.runiverse.running_session.application.running.port.in.GetRunningWaitingUsecase;
import com.runiverse.running_session.application.running.port.in.RegisterRunningSessionUsecase;
import com.runiverse.running_session.application.running.port.in.RemoveRunningSessionUsecase;
import com.runiverse.running_session.application.running.port.in.StartRunningComboUsecase;
import com.runiverse.running_session.application.running.port.in.StartRunningUsecase;
import com.runiverse.running_session.application.running.port.in.UpdateRunningLocationUsecase;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.TrackPoint;
import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotQuery;
import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotResult;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingQuery;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.presentation.common.security.JwtHandshakeInterceptor;
import com.runiverse.running_session.presentation.common.websocket.WebSocketEnvelope;
import com.runiverse.running_session.presentation.running.websocket.RunningWebSocketHandler;
import com.runiverse.running_session.presentation.running.websocket.RunningWebSocketProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.util.unit.DataSize;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
// 로그가 userId를 항상 읽지만 분기마다 호출 횟수가 달라 stubbing 검사는 끈다
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("러닝 WebSocket 핸들러 단위 테스트")
class RunningWebSocketHandlerTest {

    private static final UUID USER_ID = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final long ROOM_ID = 125L;
    // TrackPoint.MAX_SEQUENCE와 같은 값 — 구현이 바뀌면 이 상수도 같이 옮긴다
    private static final long MAX_SEQUENCE = 100_000L;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Mock
    private WebSocketSession session;
    @Mock
    private StartRunningUsecase startRunningUsecase;
    @Mock
    private GetRunningSnapshotUsecase getRunningSnapshotUsecase;
    @Mock
    private GetRunningWaitingUsecase getRunningWaitingUsecase;
    @Mock
    private RegisterRunningSessionUsecase registerRunningSessionUsecase;
    @Mock
    private RemoveRunningSessionUsecase removeRunningSessionUsecase;
    @Mock
    private ChangeLiveRunningStatusUsecase changeLiveRunningStatusUsecase;
    @Mock
    private UpdateRunningLocationUsecase updateRunningLocationUsecase;
    @Mock
    private StartRunningComboUsecase startRunningComboUsecase;
    @Mock
    private FinishRunningUsecase finishRunningUsecase;
    @Mock
    private LeaveRunningRoomUsecase leaveRunningRoomUsecase;

    private Map<String, Object> attributes;
    private RunningWebSocketHandler handler;

    @BeforeEach
    void setUp() {
        handler = new RunningWebSocketHandler(jsonMapper, startRunningUsecase, getRunningSnapshotUsecase,
                getRunningWaitingUsecase, registerRunningSessionUsecase, removeRunningSessionUsecase, changeLiveRunningStatusUsecase,
                updateRunningLocationUsecase, startRunningComboUsecase, finishRunningUsecase, leaveRunningRoomUsecase,
                new RunningWebSocketProperties(Duration.ofSeconds(10), DataSize.ofKilobytes(512)));
        // 실제 세션 속성은 ConcurrentHashMap이라 null을 거부한다 — 같은 맵으로 흉내 낸다
        attributes = new ConcurrentHashMap<>();
        attributes.put(JwtHandshakeInterceptor.USER_ID, new UserId(USER_ID));
        given(session.getId()).willReturn("session-1");
        given(session.getAttributes()).willReturn(attributes);
        given(session.isOpen()).willReturn(true);
    }

    @Test
    @DisplayName("HEALTH_CHECK를 보내면 HEALTH_CHECKED로 응답한다")
    void respondsHealthChecked() throws Exception {
        // when
        handler.handleMessage(session, new TextMessage("""
                {"event":"HEALTH_CHECK","data":{}}"""));

        // then
        WebSocketEnvelope sent = captureSent();
        assertThat(sent.event()).isEqualTo("HEALTH_CHECKED");
        assertThat((Map<?, ?>) sent.data()).isEmpty();
    }

    @Test
    @DisplayName("JSON이 깨져 봉투를 읽지 못하면 MALFORMED_MESSAGE다")
    void malformedMessage() throws Exception {
        // when
        handler.handleMessage(session, new TextMessage("this is not json"));

        // then
        assertThatError(captureSent(), "MALFORMED_MESSAGE", null);
    }

    @Test
    @DisplayName("event가 없거나 비었거나 본문이 null이면 MISSING_MESSAGE_TYPE이다")
    void missingMessageType() throws Exception {
        for (String payload : List.of("{\"data\":{}}", "{\"event\":\"  \",\"data\":{}}", "null")) {
            // given
            clearInvocations(session);

            // when
            handler.handleMessage(session, new TextMessage(payload));

            // then
            assertThatError(captureSent(), "MISSING_MESSAGE_TYPE", null);
        }
    }

    @Test
    @DisplayName("모르는 event와 서버만 보내는 메시지는 UNSUPPORTED_MESSAGE_TYPE이고 받은 event를 돌려준다")
    void unsupportedMessageType() throws Exception {
        for (String event : List.of("NOPE", "RUNNING_GOAL_PENDING", "RUNNING_STARTED")) {
            // given
            clearInvocations(session);

            // when
            handler.handleMessage(session, new TextMessage("""
                    {"event":"%s","data":{}}""".formatted(event)));

            // then
            assertThatError(captureSent(), "UNSUPPORTED_MESSAGE_TYPE", event);
        }
    }

    @Test
    @DisplayName("RUNNING_START의 방 번호가 없거나 0 이하이거나 타입이 틀리면 INVALID_REQUEST이고 유스케이스를 부르지 않는다")
    void invalidStartRequest() throws Exception {
        for (String data : List.of("{}", "{\"runningRoomId\":0}", "{\"runningRoomId\":\"abc\"}", "null")) {
            // given
            clearInvocations(session);

            // when
            handler.handleMessage(session, runningStart(data));

            // then
            assertThatError(captureSent(), "INVALID_REQUEST", "RUNNING_START");
        }
        verifyNoInteractions(startRunningUsecase, getRunningSnapshotUsecase, registerRunningSessionUsecase);
    }

    @Test
    @DisplayName("시작하면 스냅샷을 RUNNING_STARTED로 돌려주고 방 번호를 연결에 새긴다")
    void startsAndAcks() throws Exception {
        // given
        given(startRunningUsecase.handle(new StartRunningCommand(USER_ID, ROOM_ID)))
                .willReturn(new StartRunningResult(ROOM_ID, 5000));
        given(getRunningSnapshotUsecase.handle(new GetRunningSnapshotQuery(USER_ID, ROOM_ID)))
                .willReturn(new GetRunningSnapshotResult(ROOM_ID, LocalDateTime.of(2026, 12, 8, 20, 0), 5000,
                        0L, 0,
                        List.of(new GetRunningSnapshotResult.Player(USER_ID, "완두콩", null, 0, null,
                                LiveRunningStatus.RUNNING)),
                        List.of()));

        // when
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // then
        WebSocketEnvelope sent = captureSent();
        assertThat(sent.event()).isEqualTo("RUNNING_STARTED");
        Map<?, ?> data = (Map<?, ?>) sent.data();
        assertThat(((Number) data.get("runningRoomId")).longValue()).isEqualTo(ROOM_ID);
        assertThat(data.get("targetDistanceMeters")).isEqualTo(5000);
        assertThat(((Number) data.get("nextSequence")).longValue()).isZero();
        assertThat(data.get("comboPeers")).isEqualTo(List.of());
        Map<?, ?> player = (Map<?, ?>) ((List<?>) data.get("players")).getFirst();
        assertThat(player.get("userId")).isEqualTo(USER_ID.toString());
        assertThat(player.get("nickname")).isEqualTo("완두콩");
        assertThat(player.get("status")).isEqualTo("RUNNING");
        assertThat(attributes.get(RunningWebSocketHandler.RUNNING_ROOM_ID)).isEqualTo(ROOM_ID);
        ArgumentCaptor<RegisterRunningSessionCommand> registered =
                ArgumentCaptor.forClass(RegisterRunningSessionCommand.class);
        verify(registerRunningSessionUsecase).handle(registered.capture());
        assertThat(registered.getValue().userId()).isEqualTo(USER_ID);
        assertThat(registered.getValue().runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(registered.getValue().connection().id()).isEqualTo("session-1");
    }

    @Test
    @DisplayName("같은 소켓이 RUNNING_START를 다시 보내면 같은 연결로 등록해 자기를 밀어내지 않는다")
    void resendRegistersSameConnection() throws Exception {
        // given
        givenStartSucceeds();

        // when
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // then -> 등록 시각도 처음 것 그대로다
        ArgumentCaptor<RegisterRunningSessionCommand> registered =
                ArgumentCaptor.forClass(RegisterRunningSessionCommand.class);
        verify(registerRunningSessionUsecase, times(2)).handle(registered.capture());
        assertThat(registered.getAllValues().get(1).connection())
                .isSameAs(registered.getAllValues().get(0).connection());
    }

    @Test
    @DisplayName("소켓이 닫히면 등록한 그 연결 객체로 연결표에서 뺀다")
    void removesRegisteredConnectionOnClose() throws Exception {
        // given
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        ArgumentCaptor<RegisterRunningSessionCommand> registered =
                ArgumentCaptor.forClass(RegisterRunningSessionCommand.class);
        verify(registerRunningSessionUsecase).handle(registered.capture());

        // when
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);

        // then -> 다른 객체면 연결표의 값 비교가 실패해 명부에 유령이 남는다
        ArgumentCaptor<RemoveRunningSessionCommand> removed =
                ArgumentCaptor.forClass(RemoveRunningSessionCommand.class);
        verify(removeRunningSessionUsecase).handle(removed.capture());
        assertThat(removed.getValue().userId()).isEqualTo(USER_ID);
        assertThat(removed.getValue().connection()).isSameAs(registered.getValue().connection());
        // 끊김을 알릴 방과 목표 거리를 함께 넘긴다
        assertThat(removed.getValue().runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(removed.getValue().targetDistanceMeters()).isEqualTo(5000);
    }

    @Test
    @DisplayName("등록 → 본인 RUNNING → 콤보 기준선 → 스냅샷 순서다 — 다시 붙기면 상대 화면의 끊김도 풀린다")
    void changesToRunningBetweenRegisterAndSnapshot() throws Exception {
        // given
        givenStartSucceeds();

        // when
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // then -> 등록 전이면 자기 통지 · 자기가 만든 콤보 알림을 놓치고,
        //         스냅샷 뒤면 본인이 DISCONNECTED로 실리고 방금 붙은 콤보가 ack에서 빠진다
        InOrder order = inOrder(registerRunningSessionUsecase, changeLiveRunningStatusUsecase,
                startRunningComboUsecase, getRunningSnapshotUsecase);
        order.verify(registerRunningSessionUsecase).handle(any());
        order.verify(changeLiveRunningStatusUsecase).handle(
                new ChangeLiveRunningStatusCommand(USER_ID, ROOM_ID, 5000, LiveRunningStatus.RUNNING));
        order.verify(startRunningComboUsecase).handle(new StartRunningComboCommand(ROOM_ID, USER_ID));
        order.verify(getRunningSnapshotUsecase).handle(any());
    }

    @Test
    @DisplayName("목표 없는 솔로 방이면 목표 거리를 새기지 않고 끊길 때 null로 넘긴다")
    void soloRoomHasNoTarget() throws Exception {
        // given
        given(startRunningUsecase.handle(new StartRunningCommand(USER_ID, ROOM_ID)))
                .willReturn(new StartRunningResult(ROOM_ID, null));
        given(getRunningSnapshotUsecase.handle(new GetRunningSnapshotQuery(USER_ID, ROOM_ID)))
                .willReturn(new GetRunningSnapshotResult(ROOM_ID, LocalDateTime.of(2026, 12, 8, 20, 0), null,
                        0L, 0, List.of(), List.of()));
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // when
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);

        // then
        assertThat(attributes).doesNotContainKey(RunningWebSocketHandler.TARGET_DISTANCE_METERS);
        ArgumentCaptor<RemoveRunningSessionCommand> removed =
                ArgumentCaptor.forClass(RemoveRunningSessionCommand.class);
        verify(removeRunningSessionUsecase).handle(removed.capture());
        assertThat(removed.getValue().runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(removed.getValue().targetDistanceMeters()).isNull();
    }

    @Test
    @DisplayName("RUNNING_START 전에 닫힌 소켓은 뺄 연결 없이 넘긴다")
    void closeBeforeStartHasNoConnection() {
        // when
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);

        // then
        verify(removeRunningSessionUsecase).handle(new RemoveRunningSessionCommand(USER_ID, null, null, null));
    }

    @Test
    @DisplayName("시작이 거절되면 연결을 등록하지 않는다 — 다른 연결을 밀어내지 않는다")
    void rejectedStartDoesNotRegister() throws Exception {
        // given
        given(startRunningUsecase.handle(any())).willThrow(new NotRoomPlayerException());

        // when
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // then
        verifyNoInteractions(registerRunningSessionUsecase);
        assertThat(attributes).doesNotContainKey("runningConnection");
    }

    @Test
    @DisplayName("등록에서 Redis가 닿지 않으면 RUNNING_SESSION_UNAVAILABLE이고 방을 새기지 않는다")
    void registerFailureIsUnavailable() throws Exception {
        // given
        givenStartSucceeds();
        willThrow(new RunningSessionUnavailableException()).given(registerRunningSessionUsecase).handle(any());

        // when
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // then -> 앱이 다시 보내면 다시 등록한다
        assertThatError(captureSent(), "RUNNING_SESSION_UNAVAILABLE", "RUNNING_START");
        verify(getRunningSnapshotUsecase, never()).handle(any());
        verifyNoInteractions(changeLiveRunningStatusUsecase);
        assertThat(attributes).doesNotContainKey(RunningWebSocketHandler.RUNNING_ROOM_ID);
    }

    private void givenStartSucceeds() {
        given(startRunningUsecase.handle(new StartRunningCommand(USER_ID, ROOM_ID)))
                .willReturn(new StartRunningResult(ROOM_ID, 5000));
        given(getRunningSnapshotUsecase.handle(new GetRunningSnapshotQuery(USER_ID, ROOM_ID)))
                .willReturn(new GetRunningSnapshotResult(ROOM_ID, LocalDateTime.of(2026, 12, 8, 20, 0), 5000,
                        0L, 0, List.of(), List.of()));
    }

    @Test
    @DisplayName("세션이 모르는 방이면 RUNNING_SESSION_UNAVAILABLE을 그대로 내보내고 방을 새기지 않는다")
    void unknownRoom() throws Exception {
        // given
        given(startRunningUsecase.handle(any())).willThrow(new RunningSessionUnavailableException());

        // when
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // then -> 앱은 잠시 뒤 다시 보낸다(D-98)
        assertThatError(captureSent(), "RUNNING_SESSION_UNAVAILABLE", "RUNNING_START");
        verify(getRunningSnapshotUsecase, never()).handle(any());
        assertThat(attributes).doesNotContainKey(RunningWebSocketHandler.RUNNING_ROOM_ID);
    }

    @Test
    @DisplayName("유스케이스가 거절한 코드는 api-spec 문자열 그대로 나간다")
    void businessErrorCode() throws Exception {
        // given
        given(startRunningUsecase.handle(any())).willThrow(new NotRoomPlayerException());

        // when
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // then
        WebSocketEnvelope sent = captureSent();
        assertThatError(sent, "NOT_ROOM_PLAYER", "RUNNING_START");
        assertThat(((Map<?, ?>) sent.data()).get("message")).isEqualTo("이 방의 참가자가 아닙니다.");
    }

    @Test
    @DisplayName("계약에 없는 예외는 INTERNAL_SERVER_ERROR 고정 문구로 가린다")
    void masksUnexpectedError() throws Exception {
        // given
        given(startRunningUsecase.handle(any())).willThrow(new IllegalStateException("db password=secret"));

        // when
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // then
        WebSocketEnvelope sent = captureSent();
        assertThatError(sent, "INTERNAL_SERVER_ERROR", "RUNNING_START");
        assertThat(((Map<?, ?>) sent.data()).get("message")).isEqualTo("서버 오류가 발생했습니다.");
    }

    @Test
    @DisplayName("대기 입장하면 참가자 목록을 RUNNING_WAITING으로 돌려주고 연결만 올린다 — 방 번호는 새기지 않는다")
    void waitsAndAcks() throws Exception {
        // given
        givenWaitSucceeds();

        // when
        handler.handleMessage(session, runningWait("{\"runningRoomId\":125}"));

        // then
        WebSocketEnvelope sent = captureSent();
        assertThat(sent.event()).isEqualTo("RUNNING_WAITING");
        Map<?, ?> data = (Map<?, ?>) sent.data();
        assertThat(((Number) data.get("runningRoomId")).longValue()).isEqualTo(ROOM_ID);
        assertThat(data.get("scheduledStartAt")).isEqualTo("2026-12-08T20:00:00");
        assertThat(data.get("targetDistanceMeters")).isEqualTo(5000);
        Map<?, ?> player = (Map<?, ?>) ((List<?>) data.get("players")).getFirst();
        assertThat(player.get("userId")).isEqualTo(USER_ID.toString());
        assertThat(player.get("nickname")).isEqualTo("완두콩");
        assertThat(player.get("profileImageUrl")).isEqualTo("https://signed.example/profiles/301.png");
        ArgumentCaptor<RegisterRunningSessionCommand> registered =
                ArgumentCaptor.forClass(RegisterRunningSessionCommand.class);
        verify(registerRunningSessionUsecase).handle(registered.capture());
        assertThat(registered.getValue().runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(registered.getValue().connection().id()).isEqualTo("session-1");
        // 시작했다는 표시가 없어야 러닝 중 메시지가 RUNNING_NOT_STARTED로 걸린다(D-119 3)
        assertThat(attributes).doesNotContainKeys(
                RunningWebSocketHandler.RUNNING_ROOM_ID, RunningWebSocketHandler.TARGET_DISTANCE_METERS);
        // 상태는 바꾸지 않는다 — 화면 상태는 RUNNING_START부터 생긴다
        verifyNoInteractions(startRunningUsecase, changeLiveRunningStatusUsecase, getRunningSnapshotUsecase,
                startRunningComboUsecase);
    }

    @Test
    @DisplayName("대기만 하다 닫힌 소켓은 연결만 빼고 알릴 방 없이 넘긴다 — 끊김을 퍼뜨리지 않는다")
    void closeAfterWaitRemovesWithoutRoom() throws Exception {
        // given
        givenWaitSucceeds();
        handler.handleMessage(session, runningWait("{\"runningRoomId\":125}"));
        ArgumentCaptor<RegisterRunningSessionCommand> registered =
                ArgumentCaptor.forClass(RegisterRunningSessionCommand.class);
        verify(registerRunningSessionUsecase).handle(registered.capture());

        // when
        handler.afterConnectionClosed(session, CloseStatus.NORMAL);

        // then
        verify(removeRunningSessionUsecase).handle(new RemoveRunningSessionCommand(
                USER_ID, registered.getValue().connection(), null, null));
    }

    @Test
    @DisplayName("대기한 소켓으로 RUNNING_START를 보내면 같은 연결로 다시 올려 자기를 밀어내지 않고, 그때 방 번호를 새긴다")
    void waitThenStartOnSameSocket() throws Exception {
        // given
        givenWaitSucceeds();
        givenStartSucceeds();

        // when
        handler.handleMessage(session, runningWait("{\"runningRoomId\":125}"));
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));

        // then
        ArgumentCaptor<RegisterRunningSessionCommand> registered =
                ArgumentCaptor.forClass(RegisterRunningSessionCommand.class);
        verify(registerRunningSessionUsecase, times(2)).handle(registered.capture());
        assertThat(registered.getAllValues().get(1).connection())
                .isSameAs(registered.getAllValues().get(0).connection());
        assertThat(attributes.get(RunningWebSocketHandler.RUNNING_ROOM_ID)).isEqualTo(ROOM_ID);
    }

    @Test
    @DisplayName("대기 입장이 거절되면 연결을 올리지 않고 그 코드를 RUNNING_WAIT 출처로 돌려준다")
    void rejectedWaitDoesNotRegister() throws Exception {
        // given
        given(getRunningWaitingUsecase.handle(any())).willThrow(new NotRoomPlayerException());

        // when
        handler.handleMessage(session, runningWait("{\"runningRoomId\":125}"));

        // then
        assertThatError(captureSent(), "NOT_ROOM_PLAYER", "RUNNING_WAIT");
        verifyNoInteractions(registerRunningSessionUsecase);
        assertThat(attributes).doesNotContainKey("runningConnection");
    }

    @Test
    @DisplayName("대기 입장 등록에서 Redis가 닿지 않으면 RUNNING_SESSION_UNAVAILABLE이다 — 앱이 다시 보낸다")
    void waitRegisterFailureIsUnavailable() throws Exception {
        // given
        givenWaitSucceeds();
        willThrow(new RunningSessionUnavailableException()).given(registerRunningSessionUsecase).handle(any());

        // when
        handler.handleMessage(session, runningWait("{\"runningRoomId\":125}"));

        // then
        assertThatError(captureSent(), "RUNNING_SESSION_UNAVAILABLE", "RUNNING_WAIT");
    }

    @Test
    @DisplayName("방 번호가 없거나 0 이하인 대기 입장은 INVALID_REQUEST다")
    void invalidWaitRequest() throws Exception {
        // when
        handler.handleMessage(session, runningWait("{\"runningRoomId\":0}"));

        // then
        assertThatError(captureSent(), "INVALID_REQUEST", "RUNNING_WAIT");
        verifyNoInteractions(getRunningWaitingUsecase, registerRunningSessionUsecase);
    }

    @Test
    @DisplayName("S→C 전용인 RUNNING_WAITING을 클라가 보내면 UNSUPPORTED_MESSAGE_TYPE이다")
    void clientCannotSendWaiting() throws Exception {
        // when
        handler.handleMessage(session, new TextMessage("""
                {"event":"RUNNING_WAITING","data":{}}"""));

        // then
        assertThatError(captureSent(), "UNSUPPORTED_MESSAGE_TYPE", "RUNNING_WAITING");
    }

    @Test
    @DisplayName("시작한 소켓의 좌표 배치는 세션이 기억한 방 · 목표로 넘기고, 끝나지 않았으면 응답하지 않는다")
    void forwardsLocationsToStartedRoom() throws Exception {
        // given
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        given(updateRunningLocationUsecase.handle(any())).willReturn(UpdateRunningLocationResult.ofRunning());
        clearInvocations(session);

        // when -> 클라가 runningRoomId를 실어 보내도 무시한다 — 남의 방에 트랙이 쌓이지 않게
        handler.handleMessage(session, locationUpdate("""
                {"runningRoomId":999999,"locations":[%s,%s]}""".formatted(point(0), point(1))));

        // then
        ArgumentCaptor<UpdateRunningLocationCommand> command =
                ArgumentCaptor.forClass(UpdateRunningLocationCommand.class);
        verify(updateRunningLocationUsecase).handle(command.capture());
        assertThat(command.getValue().userId()).isEqualTo(USER_ID);
        assertThat(command.getValue().runningRoomId()).isEqualTo(ROOM_ID);
        assertThat(command.getValue().targetDistanceMeters()).isEqualTo(5000);
        assertThat(command.getValue().points()).extracting(TrackPoint::sequence).containsExactly(0L, 1L);
        verify(session, never()).sendMessage(any());
    }

    @Test
    @DisplayName("좌표의 필수 · 선택 값과 일시정지 구간 번호를 그대로 옮기고, 못 잰 선택 값은 null로 둔다")
    void mapsLocationFields() throws Exception {
        // given
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        given(updateRunningLocationUsecase.handle(any())).willReturn(UpdateRunningLocationResult.ofRunning());

        // when
        handler.handleMessage(session, locationUpdate("""
                {"locations":[%s,%s]}""".formatted(pointWithPauseSegment(0, "1"), pointWithoutOptionalFields(1))));

        // then
        ArgumentCaptor<UpdateRunningLocationCommand> command =
                ArgumentCaptor.forClass(UpdateRunningLocationCommand.class);
        verify(updateRunningLocationUsecase).handle(command.capture());
        assertThat(command.getValue().points()).containsExactly(
                new TrackPoint(0, 35.1795543, 129.0756416, 18.4, 6.2, 2.8, 85.3, 165, 345,
                        LocalDateTime.of(2026, 7, 25, 19, 10, 30), 1),
                new TrackPoint(1, 35.1795543, 129.0756416, null, 6.2, null, null, null, null,
                        LocalDateTime.of(2026, 7, 25, 19, 10, 30), 0));
    }

    @Test
    @DisplayName("대기 입장만 한 소켓의 좌표는 RUNNING_NOT_STARTED이고 유스케이스를 부르지 않는다")
    void waitOnlySocketCannotSendLocations() throws Exception {
        // given
        givenWaitSucceeds();
        handler.handleMessage(session, runningWait("{\"runningRoomId\":125}"));
        clearInvocations(session);

        // when
        handler.handleMessage(session, locationUpdate("""
                {"locations":[%s]}""".formatted(point(0))));

        // then
        assertThatError(captureSent(), "RUNNING_NOT_STARTED", "RUNNING_LOCATION_UPDATE");
        verifyNoInteractions(updateRunningLocationUsecase);
    }

    @Test
    @DisplayName("RUNNING_START 전의 좌표도 RUNNING_NOT_STARTED다")
    void locationsBeforeStart() throws Exception {
        // when
        handler.handleMessage(session, locationUpdate("""
                {"locations":[%s]}""".formatted(point(0))));

        // then
        assertThatError(captureSent(), "RUNNING_NOT_STARTED", "RUNNING_LOCATION_UPDATE");
        verifyNoInteractions(updateRunningLocationUsecase);
    }

    @Test
    @DisplayName("빈 배치 · 순번 상한 초과 · 일시정지 구간 번호가 없거나 null인 좌표는 INVALID_REQUEST이고 유스케이스를 부르지 않는다")
    void invalidLocationRequest() throws Exception {
        // given
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        for (String data : List.of(
                "{\"locations\":[]}",
                "{}",
                "null",
                "{\"locations\":\"abc\"}",
                "{\"locations\":[%s]}".formatted(point(MAX_SEQUENCE + 1)),
                "{\"locations\":[%s]}".formatted(point(Long.MAX_VALUE)),
                "{\"locations\":[%s]}".formatted(pointWithoutPauseSegment(0)),
                "{\"locations\":[%s]}".formatted(pointWithPauseSegment(0, "null")))) {
            clearInvocations(session);

            // when
            handler.handleMessage(session, locationUpdate(data));

            // then
            assertThatError(captureSent(), "INVALID_REQUEST", "RUNNING_LOCATION_UPDATE");
        }
        verifyNoInteractions(updateRunningLocationUsecase);
    }

    @Test
    @DisplayName("순번 상한 값 자체는 정상 좌표로 받는다")
    void acceptsSequenceAtUpperBound() throws Exception {
        // given
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        given(updateRunningLocationUsecase.handle(any())).willReturn(UpdateRunningLocationResult.ofRunning());

        // when
        handler.handleMessage(session, locationUpdate("""
                {"locations":[%s]}""".formatted(point(MAX_SEQUENCE))));

        // then
        ArgumentCaptor<UpdateRunningLocationCommand> command =
                ArgumentCaptor.forClass(UpdateRunningLocationCommand.class);
        verify(updateRunningLocationUsecase).handle(command.capture());
        assertThat(command.getValue().points()).extracting(TrackPoint::sequence).containsExactly(MAX_SEQUENCE);
    }

    @Test
    @DisplayName("유스케이스가 튕겨낸 코드는 RUNNING_LOCATION_UPDATE 출처의 ERROR다 — 거리 Redis 실패 · 일시정지 구간 감소")
    void locationBusinessErrors() throws Exception {
        // given
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        given(updateRunningLocationUsecase.handle(any()))
                .willThrow(new RunningTrackUnavailableException(), new PauseSegmentDecreasedException());

        for (String code : List.of("RUNNING_TRACK_UNAVAILABLE", "PAUSE_SEGMENT_DECREASED")) {
            clearInvocations(session);

            // when
            handler.handleMessage(session, locationUpdate("""
                    {"locations":[%s]}""".formatted(point(0))));

            // then
            assertThatError(captureSent(), code, "RUNNING_LOCATION_UPDATE");
        }
    }

    @Test
    @DisplayName("끝난 참가자의 늦은 배치면 RUNNING_FINISHED를 다시 보낸다 — 앱이 로컬 트랙을 지운다")
    void resendsFinishedForLateBatch() throws Exception {
        // given
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        given(updateRunningLocationUsecase.handle(any())).willReturn(UpdateRunningLocationResult.ofFinished());
        clearInvocations(session);

        // when
        handler.handleMessage(session, locationUpdate("""
                {"locations":[%s]}""".formatted(point(0))));

        // then
        WebSocketEnvelope sent = captureSent();
        assertThat(sent.event()).isEqualTo("RUNNING_FINISHED");
    }

    @Test
    @DisplayName("S→C 전용인 RUNNING_FINISHED를 클라가 보내면 UNSUPPORTED_MESSAGE_TYPE이다")
    void clientCannotSendFinished() throws Exception {
        // when
        handler.handleMessage(session, new TextMessage("""
                {"event":"RUNNING_FINISHED","data":{}}"""));

        // then
        assertThatError(captureSent(), "UNSUPPORTED_MESSAGE_TYPE", "RUNNING_FINISHED");
    }

    @Test
    @DisplayName("RUNNING_PAUSE · RUNNING_RESUME은 세션이 기억한 방 · 목표로 PAUSED · RUNNING으로 바꾸고 ack를 보내지 않는다")
    void pauseAndResumeChangeStatus() throws Exception {
        // given
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        clearInvocations(session, changeLiveRunningStatusUsecase);

        // when
        handler.handleMessage(session, liveStatus("RUNNING_PAUSE", "{}"));
        handler.handleMessage(session, liveStatus("RUNNING_RESUME", "{}"));

        // then
        InOrder order = inOrder(changeLiveRunningStatusUsecase);
        order.verify(changeLiveRunningStatusUsecase).handle(
                new ChangeLiveRunningStatusCommand(USER_ID, ROOM_ID, 5000, LiveRunningStatus.PAUSED));
        order.verify(changeLiveRunningStatusUsecase).handle(
                new ChangeLiveRunningStatusCommand(USER_ID, ROOM_ID, 5000, LiveRunningStatus.RUNNING));
        verify(session, never()).sendMessage(any());
    }

    @Test
    @DisplayName("일시정지는 data를 보지 않는다 — 없거나 null이어도 처리한다")
    void pauseIgnoresData() throws Exception {
        // given
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        clearInvocations(session, changeLiveRunningStatusUsecase);

        // when
        handler.handleMessage(session, new TextMessage("{\"event\":\"RUNNING_PAUSE\"}"));
        handler.handleMessage(session, liveStatus("RUNNING_PAUSE", "null"));

        // then
        verify(changeLiveRunningStatusUsecase, times(2)).handle(
                new ChangeLiveRunningStatusCommand(USER_ID, ROOM_ID, 5000, LiveRunningStatus.PAUSED));
        verify(session, never()).sendMessage(any());
    }

    @Test
    @DisplayName("RUNNING_START 전의 일시정지 · 재개는 RUNNING_NOT_STARTED이고 상태를 바꾸지 않는다")
    void liveStatusBeforeStart() throws Exception {
        for (String event : List.of("RUNNING_PAUSE", "RUNNING_RESUME")) {
            // given
            clearInvocations(session);

            // when
            handler.handleMessage(session, liveStatus(event, "{}"));

            // then
            assertThatError(captureSent(), "RUNNING_NOT_STARTED", event);
        }
        verifyNoInteractions(changeLiveRunningStatusUsecase);
    }

    @Test
    @DisplayName("대기 입장만 한 소켓의 일시정지도 RUNNING_NOT_STARTED다")
    void waitOnlySocketCannotPause() throws Exception {
        // given
        givenWaitSucceeds();
        handler.handleMessage(session, runningWait("{\"runningRoomId\":125}"));
        clearInvocations(session);

        // when
        handler.handleMessage(session, liveStatus("RUNNING_PAUSE", "{}"));

        // then
        assertThatError(captureSent(), "RUNNING_NOT_STARTED", "RUNNING_PAUSE");
        verifyNoInteractions(changeLiveRunningStatusUsecase);
    }

    @Test
    @DisplayName("RUNNING_FINISH를 보내면 시작한 방으로 유스케이스를 태우고 RUNNING_FINISHED로 응답한다")
    void respondsRunningFinished() throws Exception {
        // given
        startedAndCleared();
        given(finishRunningUsecase.handle(any())).willReturn(GoalCheck.reached());

        // when
        handler.handleMessage(session, runningFinish("{\"forced\":false}"));

        // then -> 클라는 이 ack를 받고 로컬 트랙을 지운다. ack에는 싣는 것이 없다 — 메인처럼 빈 data다(내 결과는 M4)
        WebSocketEnvelope sent = captureSent();
        assertThat(sent.event()).isEqualTo("RUNNING_FINISHED");
        assertThat((Map<?, ?>) sent.data()).isEmpty();
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, USER_ID, false));
    }

    @Test
    @DisplayName("조기 종료 의사는 그대로 유스케이스에 전달된다")
    void passesForcedFlag() throws Exception {
        // given
        startedAndCleared();
        given(finishRunningUsecase.handle(any())).willReturn(GoalCheck.reached());

        // when -> forced는 의사일 뿐 최종 상태는 서버가 확정한 거리로 정해진다
        handler.handleMessage(session, runningFinish("{\"forced\":true}"));

        // then
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, USER_ID, true));
    }

    @Test
    @DisplayName("다 뛰었다고 보고 누른 종료가 미뤄지면 ack 대신 남은 거리를 보낸다")
    void sendsGoalPendingWhenUserFinishIsDeferred() throws Exception {
        // given -> 화면으로는 다 뛰었지만 서버 확정 거리는 40m 모자란다
        startedAndCleared();
        given(finishRunningUsecase.handle(any())).willReturn(GoalCheck.pending(40));

        // when
        handler.handleMessage(session, runningFinish("{\"forced\":false}"));

        // then -> 확정하지 않았으니 RUNNING_FINISHED를 보내면 클라가 로컬 트랙을 지워 버린다
        WebSocketEnvelope sent = captureSent();
        assertThat(sent.event()).isEqualTo("RUNNING_GOAL_PENDING");
        assertThat(((Map<?, ?>) sent.data()).get("remainingMeters")).isEqualTo(40);
    }

    @Test
    @DisplayName("RUNNING_START 없이 종료를 보내면 RUNNING_NOT_STARTED로 응답한다")
    void rejectsFinishBeforeStart() throws Exception {
        // when -> 시작 표시가 없으면 무엇을 끝낼지 모른다
        handler.handleMessage(session, runningFinish("{\"forced\":false}"));

        // then
        assertThatError(captureSent(), "RUNNING_NOT_STARTED", "RUNNING_FINISH");
        verifyNoInteractions(finishRunningUsecase);
    }

    @Test
    @DisplayName("대기 입장만 한 소켓의 종료도 RUNNING_NOT_STARTED다")
    void waitOnlySocketCannotFinish() throws Exception {
        // given
        givenWaitSucceeds();
        handler.handleMessage(session, runningWait("{\"runningRoomId\":125}"));
        clearInvocations(session);

        // when
        handler.handleMessage(session, runningFinish("{\"forced\":true}"));

        // then -> 시작 표시는 RUNNING_START만 새긴다(D-119 3)
        assertThatError(captureSent(), "RUNNING_NOT_STARTED", "RUNNING_FINISH");
        verifyNoInteractions(finishRunningUsecase);
    }

    @Test
    @DisplayName("forced가 없거나 타입이 틀리면 유스케이스를 태우지 않고 INVALID_REQUEST로 응답한다")
    void respondsInvalidRequestWithoutForced() throws Exception {
        startedAndCleared();
        for (String data : List.of("{}", "{\"forced\":\"yes\"}", "null")) {
            // given
            clearInvocations(session);

            // when -> WS에는 @Valid 파이프라인이 없어 핸들러가 직접 걸러야 한다
            handler.handleMessage(session, runningFinish(data));

            // then
            assertThatError(captureSent(), "INVALID_REQUEST", "RUNNING_FINISH");
        }
        verifyNoInteractions(finishRunningUsecase);
    }

    @Test
    @DisplayName("종료 유스케이스가 튕겨내면 그 에러 코드를 ERROR로 돌려준다")
    void respondsFinishUsecaseErrorCode() throws Exception {
        // given
        startedAndCleared();
        willThrow(new NotRoomPlayerException()).given(finishRunningUsecase).handle(any());

        // when
        handler.handleMessage(session, runningFinish("{\"forced\":false}"));

        // then -> ack 대신 코드가 나간다. 클라는 로컬 트랙을 지우지 않는다
        assertThatError(captureSent(), "NOT_ROOM_PLAYER", "RUNNING_FINISH");
    }

    @Test
    @DisplayName("다른 연결이 같은 러닝을 끝내는 중이면 RUNNING_TRACK_UNAVAILABLE로 응답한다")
    void respondsTrackUnavailableWhileAnotherFinishRuns() throws Exception {
        // given -> 다시 붙기 전 소켓 등이 끝내기 임대를 쥐고 있다
        startedAndCleared();
        willThrow(new RunningFinishInProgressException()).given(finishRunningUsecase).handle(any());

        // when
        handler.handleMessage(session, runningFinish("{\"forced\":false}"));

        // then -> 앱은 '다시 길게 눌러주세요'로 안내한다 — 다시 누르면 앞 요청이 끝나 ack가 나간다(D-82)
        assertThatError(captureSent(), "RUNNING_TRACK_UNAVAILABLE", "RUNNING_FINISH");
    }

    @Test
    @DisplayName("종료에 실린 runningRoomId도 무시하고 시작한 방을 끝낸다")
    void ignoresClientSuppliedRoomIdOnFinish() throws Exception {
        // given -> 남의 방을 지정해 끝내지 못하게 한다
        startedAndCleared();
        given(finishRunningUsecase.handle(any())).willReturn(GoalCheck.reached());

        // when
        handler.handleMessage(session, runningFinish("{\"runningRoomId\":999999,\"forced\":false}"));

        // then
        verify(finishRunningUsecase).handle(new FinishRunningCommand(ROOM_ID, USER_ID, false));
    }

    @Test
    @DisplayName("ack를 놓친 클라가 다시 보내도 RUNNING_FINISHED를 또 준다")
    void acksRepeatedFinish() throws Exception {
        // given -> 시작 표시를 지우면 재전송이 RUNNING_NOT_STARTED로 걸려 클라가 로컬 트랙을 영영 못 지운다.
        //          멱등은 유스케이스가 책임진다
        startedAndCleared();
        given(finishRunningUsecase.handle(any())).willReturn(GoalCheck.reached());
        handler.handleMessage(session, runningFinish("{\"forced\":false}"));
        clearInvocations(session);

        // when
        handler.handleMessage(session, runningFinish("{\"forced\":false}"));

        // then
        assertThat(captureSent().event()).isEqualTo("RUNNING_FINISHED");
        verify(finishRunningUsecase, times(2)).handle(new FinishRunningCommand(ROOM_ID, USER_ID, false));
    }

    @Test
    @DisplayName("RUNNING_LEAVE를 보내면 이탈하고 연결을 방에서 뺀 뒤 빈 RUNNING_LEFT로 응답한다 — 끊김은 알리지 않는다")
    void respondsRunningLeft() throws Exception {
        // given -> 대기 입장한 연결이다
        givenWaitSucceeds();
        handler.handleMessage(session, runningWait("{\"runningRoomId\":125}"));
        clearInvocations(session);

        // when
        handler.handleMessage(session, runningLeave("{\"runningRoomId\":125}"));

        // then -> 방 번호 없이 빼므로 DISCONNECTED가 퍼지지 않는다
        WebSocketEnvelope sent = captureSent();
        assertThat(sent.event()).isEqualTo("RUNNING_LEFT");
        assertThat((Map<?, ?>) sent.data()).isEmpty();
        InOrder inOrder = inOrder(leaveRunningRoomUsecase, removeRunningSessionUsecase);
        inOrder.verify(leaveRunningRoomUsecase).handle(new LeaveRunningRoomCommand(USER_ID, ROOM_ID));
        ArgumentCaptor<RemoveRunningSessionCommand> removed = ArgumentCaptor.forClass(RemoveRunningSessionCommand.class);
        inOrder.verify(removeRunningSessionUsecase).handle(removed.capture());
        assertThat(removed.getValue().userId()).isEqualTo(USER_ID);
        assertThat(removed.getValue().connection()).isNotNull();
        assertThat(removed.getValue().runningRoomId()).isNull();
    }

    @Test
    @DisplayName("뛰는 중이면 RUNNING_LEAVE_UNAVAILABLE로 거절하고 연결은 방에 남긴다")
    void rejectsLeaveWhileRunning() throws Exception {
        // given
        willThrow(new RunningLeaveUnavailableException()).given(leaveRunningRoomUsecase).handle(any());

        // when
        handler.handleMessage(session, runningLeave("{\"runningRoomId\":125}"));

        // then
        assertThatError(captureSent(), "RUNNING_LEAVE_UNAVAILABLE", "RUNNING_LEAVE");
        verifyNoInteractions(removeRunningSessionUsecase);
    }

    @Test
    @DisplayName("이미 나갔으면 NOT_ROOM_PLAYER로 거절한다 — 앱은 홈으로 간다")
    void rejectsRepeatedLeave() throws Exception {
        // given
        willThrow(new NotRoomPlayerException()).given(leaveRunningRoomUsecase).handle(any());

        // when
        handler.handleMessage(session, runningLeave("{\"runningRoomId\":125}"));

        // then
        assertThatError(captureSent(), "NOT_ROOM_PLAYER", "RUNNING_LEAVE");
    }

    @Test
    @DisplayName("방 번호가 없으면 INVALID_REQUEST로 거절하고 유스케이스를 부르지 않는다")
    void rejectsLeaveWithoutRoom() throws Exception {
        // when
        handler.handleMessage(session, runningLeave("{}"));

        // then
        assertThatError(captureSent(), "INVALID_REQUEST", "RUNNING_LEAVE");
        verifyNoInteractions(leaveRunningRoomUsecase);
    }

    @Test
    @DisplayName("클라는 RUNNING_LEFT · RUNNING_MEMBERS_UPDATED를 보낼 수 없다")
    void clientCannotSendLeaveAcks() throws Exception {
        // when
        handler.handleMessage(session, liveStatus("RUNNING_MEMBERS_UPDATED", "{}"));

        // then
        assertThatError(captureSent(), "UNSUPPORTED_MESSAGE_TYPE", "RUNNING_MEMBERS_UPDATED");
    }

    private static TextMessage runningLeave(String data) {
        return new TextMessage("""
                {"event":"RUNNING_LEAVE","data":%s}""".formatted(data));
    }

    // RUNNING_START로 시작 표시를 새긴 뒤 그때 나간 메시지는 비운다
    private void startedAndCleared() throws Exception {
        givenStartSucceeds();
        handler.handleMessage(session, runningStart("{\"runningRoomId\":125}"));
        clearInvocations(session);
    }

    private static TextMessage runningFinish(String data) {
        return new TextMessage("""
                {"event":"RUNNING_FINISH","data":%s}""".formatted(data));
    }

    private void givenWaitSucceeds() {
        given(getRunningWaitingUsecase.handle(new GetRunningWaitingQuery(USER_ID, ROOM_ID)))
                .willReturn(new GetRunningWaitingResult(ROOM_ID, LocalDateTime.of(2026, 12, 8, 20, 0), 5000,
                        List.of(new GetRunningWaitingResult.Player(USER_ID, "완두콩",
                                "https://signed.example/profiles/301.png"))));
    }

    private static TextMessage runningWait(String data) {
        return new TextMessage("""
                {"event":"RUNNING_WAIT","data":%s}""".formatted(data));
    }

    private static TextMessage runningStart(String data) {
        return new TextMessage("""
                {"event":"RUNNING_START","data":%s}""".formatted(data));
    }

    private static TextMessage liveStatus(String event, String data) {
        return new TextMessage("""
                {"event":"%s","data":%s}""".formatted(event, data));
    }

    private static TextMessage locationUpdate(String data) {
        return new TextMessage("""
                {"event":"RUNNING_LOCATION_UPDATE","data":%s}""".formatted(data));
    }

    // 단말이 모두 잰 정상 좌표
    private static String point(long sequence) {
        return pointWithPauseSegment(sequence, "0");
    }

    // 일시정지 구간 번호만 바꾼 좌표 — JSON 조각을 그대로 받아 null도 재현한다
    private static String pointWithPauseSegment(long sequence, String pauseSegment) {
        return """
                {"sequence":%d,"latitude":35.1795543,"longitude":129.0756416,\
                "altitudeMeters":18.4,"accuracyMeters":6.2,"speedMetersPerSecond":2.8,\
                "headingDegrees":85.3,"cadenceSpm":165,"currentPaceSecondsPerKm":345,\
                "recordedAt":"2026-07-25T19:10:30","pauseSegment":%s}"""
                .formatted(sequence, pauseSegment);
    }

    // 단말이 못 잰 값을 뺀 좌표 — 거리 계산에 필요한 값만 담았다
    private static String pointWithoutOptionalFields(long sequence) {
        return """
                {"sequence":%d,"latitude":35.1795543,"longitude":129.0756416,\
                "accuracyMeters":6.2,"recordedAt":"2026-07-25T19:10:30","pauseSegment":0}"""
                .formatted(sequence);
    }

    // pauseSegment 칸이 아예 없는 좌표 — 일시정지 번호를 모르는 클라가 보내는 모양이다
    private static String pointWithoutPauseSegment(long sequence) {
        return """
                {"sequence":%d,"latitude":35.1795543,"longitude":129.0756416,\
                "accuracyMeters":6.2,"recordedAt":"2026-07-25T19:10:30"}""".formatted(sequence);
    }

    private WebSocketEnvelope captureSent() throws Exception {
        ArgumentCaptor<TextMessage> captor = ArgumentCaptor.forClass(TextMessage.class);
        verify(session).sendMessage(captor.capture());
        return jsonMapper.readValue(captor.getValue().getPayload(), WebSocketEnvelope.class);
    }

    private void assertThatError(WebSocketEnvelope sent, String code, String sourceType) {
        assertThat(sent.event()).isEqualTo("ERROR");
        Map<?, ?> data = (Map<?, ?>) sent.data();
        assertThat(data.get("code")).isEqualTo(code);
        assertThat(data.get("sourceType")).isEqualTo(sourceType);
    }
}
