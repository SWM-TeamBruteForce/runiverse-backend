package com.runiverse.running_session.presentation.running.websocket;

import com.runiverse.running_session.application.common.exception.BusinessException;
import com.runiverse.running_session.application.common.exception.ErrorCode;
import com.runiverse.running_session.application.running.command.combo.StartRunningComboCommand;
import com.runiverse.running_session.application.running.command.finish.FinishRunningCommand;
import com.runiverse.running_session.application.running.command.leave.LeaveRunningRoomCommand;
import com.runiverse.running_session.application.running.command.location.UpdateRunningLocationCommand;
import com.runiverse.running_session.application.running.command.location.UpdateRunningLocationResult;
import com.runiverse.running_session.application.running.command.session.RegisterRunningSessionCommand;
import com.runiverse.running_session.application.running.command.session.RemoveRunningSessionCommand;
import com.runiverse.running_session.application.running.command.start.StartRunningCommand;
import com.runiverse.running_session.application.running.command.start.StartRunningResult;
import com.runiverse.running_session.application.running.command.status.ChangeLiveRunningStatusCommand;
import com.runiverse.running_session.application.running.common.GoalCheck;
import com.runiverse.running_session.application.running.port.in.ChangeLiveRunningStatusUsecase;
import com.runiverse.running_session.application.running.port.in.FinishRunningUsecase;
import com.runiverse.running_session.application.running.port.in.GetRunningSnapshotUsecase;
import com.runiverse.running_session.application.running.port.in.GetRunningWaitingUsecase;
import com.runiverse.running_session.application.running.port.in.LeaveRunningRoomUsecase;
import com.runiverse.running_session.application.running.port.in.RegisterRunningSessionUsecase;
import com.runiverse.running_session.application.running.port.in.RemoveRunningSessionUsecase;
import com.runiverse.running_session.application.running.port.in.StartRunningComboUsecase;
import com.runiverse.running_session.application.running.port.in.StartRunningUsecase;
import com.runiverse.running_session.application.running.port.in.UpdateRunningLocationUsecase;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.RunningConnection;
import com.runiverse.running_session.application.running.port.out.TrackPoint;
import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotQuery;
import com.runiverse.running_session.application.running.query.snapshot.GetRunningSnapshotResult;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingQuery;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.presentation.common.security.JwtHandshakeInterceptor;
import com.runiverse.running_session.presentation.common.websocket.WebSocketEnvelope;
import com.runiverse.running_session.presentation.running.websocket.message.ErrorPayload;
import com.runiverse.running_session.presentation.running.websocket.message.RunningFinishRequest;
import com.runiverse.running_session.presentation.running.websocket.message.RunningGoalPendingPayload;
import com.runiverse.running_session.presentation.running.websocket.message.RunningLeaveRequest;
import com.runiverse.running_session.presentation.running.websocket.message.RunningLocationUpdateRequest;
import com.runiverse.running_session.presentation.running.websocket.message.RunningMessageType;
import com.runiverse.running_session.presentation.running.websocket.message.RunningStartRequest;
import com.runiverse.running_session.presentation.running.websocket.message.RunningStartedPayload;
import com.runiverse.running_session.presentation.running.websocket.message.RunningWaitRequest;
import com.runiverse.running_session.presentation.running.websocket.message.RunningWaitingPayload;
import com.runiverse.running_session.presentation.running.websocket.message.RunningWebSocketErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

// 러닝 WS — 메시지 계약은 메인과 같다(api-spec 5). 지금은 HEALTH_CHECK · RUNNING_WAIT · RUNNING_START ·
// RUNNING_LOCATION_UPDATE · RUNNING_PAUSE · RUNNING_RESUME · RUNNING_FINISH · RUNNING_LEAVE를 받는다.
// RUNNING_WAIT(확정 뒤 대기 입장, D-119) · RUNNING_LEAVE(확정 뒤 이탈, D-123)는 세션에만 있다.
// 끝내기는 그 기능과 함께 더한다. 콤보는 RUNNING_START에서 세우고 알림(RUNNING_COMBO_UPDATED)은 방 채널로 나간다
@Slf4j
@Component
@RequiredArgsConstructor
public class RunningWebSocketHandler extends TextWebSocketHandler {

    // RUNNING_START가 정한 방 — 끊길 때 알릴 방이고, 다음 단계의 러닝 중 메시지가 이 값으로 방을 안다.
    // 시작했다는 표시이기도 하다 — 대기 입장은 새기지 않는다(D-119 3)
    public static final String RUNNING_ROOM_ID = "runningRoomId";
    // 그 방의 목표 거리 — 끊김 통지에 싣는다. 목표 없는 솔로 방은 키가 없다(속성 맵이 null을 받지 않는다)
    public static final String TARGET_DISTANCE_METERS = "targetDistanceMeters";
    // 전송을 한 줄로 세우는 래퍼를 연결에 하나만 둔다
    private static final String OUTBOUND = "outbound";
    // 연결표에 올린 연결 — 끊길 때 같은 객체로 빼야 새 연결이 가져간 자리를 건드리지 않는다
    private static final String CONNECTION = "runningConnection";

    private final JsonMapper jsonMapper;
    private final StartRunningUsecase startRunningUsecase;
    private final GetRunningSnapshotUsecase getRunningSnapshotUsecase;
    private final GetRunningWaitingUsecase getRunningWaitingUsecase;
    private final RegisterRunningSessionUsecase registerRunningSessionUsecase;
    private final RemoveRunningSessionUsecase removeRunningSessionUsecase;
    private final ChangeLiveRunningStatusUsecase changeLiveRunningStatusUsecase;
    private final UpdateRunningLocationUsecase updateRunningLocationUsecase;
    private final StartRunningComboUsecase startRunningComboUsecase;
    private final FinishRunningUsecase finishRunningUsecase;
    private final LeaveRunningRoomUsecase leaveRunningRoomUsecase;
    private final RunningWebSocketProperties properties;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        // 연결만으로는 아무것도 등록하지 않는다 — 어느 방인지는 RUNNING_WAIT · RUNNING_START가 정한다
        log.info("[러닝] WebSocket 연결 - userId={}, sessionId={}", userId(session), session.getId());
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
        WebSocketEnvelope envelope;
        try {
            envelope = jsonMapper.readValue(message.getPayload(), WebSocketEnvelope.class);
        } catch (JacksonException e) {
            log.warn("[러닝] WebSocket 봉투 읽기 실패 - userId={}", userId(session));
            sendError(session, RunningWebSocketErrorCode.MALFORMED_MESSAGE, null);
            return;
        }
        // 본문이 JSON null이면 봉투 자체가 없다 — 알려진 형식 오류를 서버 오류로 잘못 가르지 않게 먼저 본다
        if (envelope == null || envelope.event() == null || envelope.event().isBlank()) {
            sendError(session, RunningWebSocketErrorCode.MISSING_MESSAGE_TYPE, null);
            return;
        }
        String event = envelope.event();
        RunningMessageType type = RunningMessageType.from(event).orElse(null);
        if (type == null) {
            sendError(session, RunningWebSocketErrorCode.UNSUPPORTED_MESSAGE_TYPE, event);
            return;
        }
        try {
            switch (type) {
                case HEALTH_CHECK -> send(session, RunningMessageType.HEALTH_CHECKED.message());
                case RUNNING_WAIT -> handleRunningWait(session, envelope);
                case RUNNING_START -> handleRunningStart(session, envelope);
                case RUNNING_LOCATION_UPDATE -> handleLocationUpdate(session, envelope);
                case RUNNING_PAUSE -> handleLiveStatus(session, envelope, LiveRunningStatus.PAUSED);
                case RUNNING_RESUME -> handleLiveStatus(session, envelope, LiveRunningStatus.RUNNING);
                case RUNNING_FINISH -> handleRunningFinish(session, envelope);
                case RUNNING_LEAVE -> handleRunningLeave(session, envelope);
                // HEALTH_CHECKED · RUNNING_WAITING · RUNNING_STARTED · RUNNING_FINISHED · ERROR 등은 S→C 전용이다
                default -> sendError(session, RunningWebSocketErrorCode.UNSUPPORTED_MESSAGE_TYPE, event);
            }
        } catch (RuntimeException e) {
            // 마지막 그물 — 계약된 코드로 답한 예외는 여기 오지 않는다. 원인은 스택째 남기고 앱에는 고정 문구만 보낸다.
            // 전송마저 실패하면 그대로 올려 컨테이너가 연결을 정리한다
            log.error("[러닝] WebSocket 처리 실패 - userId={}, event={}", userId(session), event, e);
            sendError(session, RunningWebSocketErrorCode.INTERNAL_SERVER_ERROR, event);
        }
    }

    // 확정 뒤 대기 입장 — 상태는 바꾸지 않고 연결만 방에 올려 대기 중 알림을 받게 한다(D-119).
    // 방 번호를 새기지 않으므로 이 연결은 RUNNING_START 전까지 러닝 중 메시지를 보낼 수 없고, 끊겨도 끊김을 알리지 않는다
    private void handleRunningWait(WebSocketSession session, WebSocketEnvelope envelope) throws IOException {
        RunningWaitRequest request;
        try {
            request = jsonMapper.convertValue(envelope.data(), RunningWaitRequest.class);
        } catch (JacksonException | IllegalArgumentException e) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        if (request == null || !request.isValid()) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        UserId userId = userId(session);
        GetRunningWaitingResult waiting;
        try {
            waiting = getRunningWaitingUsecase.handle(new GetRunningWaitingQuery(userId.value(), request.runningRoomId()));
            // 통과한 연결만 올린다 — 모르는 방 · 참가자 아님이면 다른 연결을 밀어내지 않는다.
            // 이어서 같은 소켓으로 RUNNING_START를 보내면 같은 연결이라 자기를 닫지 않는다.
            // 등록에서 Redis가 닿지 않으면 시작과 같이 RUNNING_SESSION_UNAVAILABLE로 다시 보내게 한다
            registerRunningSessionUsecase.handle(new RegisterRunningSessionCommand(
                    userId.value(), request.runningRoomId(), connection(session)));
        } catch (BusinessException e) {
            log.info("[러닝] 대기 입장 거절 - userId={}, runningRoomId={}, code={}",
                    userId, request.runningRoomId(), e.getErrorCode().getCode());
            sendError(session, e.getErrorCode(), envelope.event());
            return;
        }
        send(session, RunningMessageType.RUNNING_WAITING.message(RunningWaitingPayload.from(waiting)));
    }

    // 확정 뒤 이탈 — 시작하지 않은 참가만 나간다(D-123). 나간 연결은 방에서 빼고 ack를 보낸다.
    // 대기 입장만 한 연결이라 방 번호를 새기지 않아 끊김(DISCONNECTED)은 알리지 않는다
    private void handleRunningLeave(WebSocketSession session, WebSocketEnvelope envelope) throws IOException {
        RunningLeaveRequest request;
        try {
            request = jsonMapper.convertValue(envelope.data(), RunningLeaveRequest.class);
        } catch (JacksonException | IllegalArgumentException e) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        if (request == null || !request.isValid()) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        UserId userId = userId(session);
        try {
            leaveRunningRoomUsecase.handle(new LeaveRunningRoomCommand(userId.value(), request.runningRoomId()));
        } catch (BusinessException e) {
            log.info("[러닝] 확정 뒤 이탈 거절 - userId={}, runningRoomId={}, code={}",
                    userId, request.runningRoomId(), e.getErrorCode().getCode());
            sendError(session, e.getErrorCode(), envelope.event());
            return;
        }
        // 이 연결이 명부에 없으면(대기 입장 없이 보냈다) 빼는 것이 없다
        removeRunningSessionUsecase.handle(new RemoveRunningSessionCommand(userId.value(), connection(session), null, null));
        send(session, RunningMessageType.RUNNING_LEFT.message());
    }

    // 방 시작 · 참가자 시작을 하고 스냅샷을 ack로 돌려준다 — 첫 진입과 다시 붙기가 같다
    private void handleRunningStart(WebSocketSession session, WebSocketEnvelope envelope) throws IOException {
        RunningStartRequest request;
        try {
            request = jsonMapper.convertValue(envelope.data(), RunningStartRequest.class);
        } catch (JacksonException | IllegalArgumentException e) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        if (request == null || !request.isValid()) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        UserId userId = userId(session);
        GetRunningSnapshotResult snapshot;
        try {
            StartRunningResult result = startRunningUsecase.handle(
                    new StartRunningCommand(userId.value(), request.runningRoomId()));
            // 시작이 통과한 연결만 올린다 — 모르는 방 · 참가자 아님이면 다른 연결을 밀어내지 않는다.
            // 같은 소켓의 재전송은 같은 연결이라 자기를 닫지 않는다
            registerRunningSessionUsecase.handle(new RegisterRunningSessionCommand(
                    userId.value(), request.runningRoomId(), connection(session)));
            // 등록한 연결은 끊길 때 이 방에 끊김을 알린다 — 스냅샷이 실패해도 새겨 둔다
            remember(session, result);
            // 등록 뒤, 스냅샷 전에 올린다 — 등록 전이면 자기 상태 통지를 놓치고,
            // 스냅샷 뒤면 본인이 상태 없음(DISCONNECTED)으로 실린다. 다시 붙기면 상대 화면의 끊김도 여기서 풀린다(메인과 같다)
            changeLiveRunningStatusUsecase.handle(new ChangeLiveRunningStatusCommand(userId.value(),
                    request.runningRoomId(), result.targetDistanceMeters(), LiveRunningStatus.RUNNING));
            // 등록 뒤에 세운다 — 먼저 세우면 자기가 만든 콤보의 알림을 놓친다.
            // 스냅샷 전이다 — 뒤집히면 방금 붙은 콤보가 ack에서 빠져 다음 좌표 배치까지 화면이 빈다(메인과 같다)
            startRunningComboUsecase.handle(new StartRunningComboCommand(
                    request.runningRoomId(), userId.value()));
            snapshot = getRunningSnapshotUsecase.handle(
                    new GetRunningSnapshotQuery(userId.value(), request.runningRoomId()));
        } catch (BusinessException e) {
            log.info("[러닝] 시작 거절 - userId={}, runningRoomId={}, code={}",
                    userId, request.runningRoomId(), e.getErrorCode().getCode());
            sendError(session, e.getErrorCode(), envelope.event());
            return;
        }
        send(session, RunningMessageType.RUNNING_STARTED.message(RunningStartedPayload.from(snapshot)));
    }

    // ack 없음 — 진행은 방 채널로 나간다. 끝난 참가자의 늦은 배치에만 RUNNING_FINISHED를 다시 보낸다
    private void handleLocationUpdate(WebSocketSession session, WebSocketEnvelope envelope) throws IOException {
        RunningLocationUpdateRequest request;
        try {
            request = jsonMapper.convertValue(envelope.data(), RunningLocationUpdateRequest.class);
        } catch (JacksonException | IllegalArgumentException e) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        if (request == null || !request.isValid()) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        Long startedRoomId = (Long) session.getAttributes().get(RUNNING_ROOM_ID);
        // RUNNING_START를 통과하지 않은 연결은 정해진 방이 없다 — 대기 입장만 한 연결도 같다(D-119 3)
        if (startedRoomId == null) {
            sendError(session, RunningWebSocketErrorCode.RUNNING_NOT_STARTED, envelope.event());
            return;
        }
        UpdateRunningLocationResult result;
        try {
            result = updateRunningLocationUsecase.handle(new UpdateRunningLocationCommand(
                    userId(session).value(), startedRoomId,
                    (Integer) session.getAttributes().get(TARGET_DISTANCE_METERS),
                    toTrackPoints(request)));
        } catch (BusinessException e) {
            sendError(session, e.getErrorCode(), envelope.event());
            return;
        }
        if (result.finished()) {
            send(session, RunningMessageType.RUNNING_FINISHED.message());
        }
    }

    // 상태가 걸린 요청이라 ack가 있다 — 클라는 이걸 받고 로컬 트랙을 지운다. ack에는 싣는 것이 없다(내 결과는 M4, D-92 · D-94).
    // 확정하지 못한 forced=false만 ack 대신 남은 거리를 받는다
    private void handleRunningFinish(WebSocketSession session, WebSocketEnvelope envelope) throws IOException {
        RunningFinishRequest request;
        try {
            request = jsonMapper.convertValue(envelope.data(), RunningFinishRequest.class);
        } catch (JacksonException | IllegalArgumentException e) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        if (request == null || !request.isValid()) {
            sendError(session, RunningWebSocketErrorCode.INVALID_REQUEST, envelope.event());
            return;
        }
        Long startedRoomId = (Long) session.getAttributes().get(RUNNING_ROOM_ID);
        // 좌표 배치와 같은 규칙 — 대기 입장만 한 연결도 시작 표시가 없다(D-119 3)
        if (startedRoomId == null) {
            sendError(session, RunningWebSocketErrorCode.RUNNING_NOT_STARTED, envelope.event());
            return;
        }
        GoalCheck result;
        try {
            result = finishRunningUsecase.handle(new FinishRunningCommand(
                    startedRoomId, userId(session).value(), request.forced()));
        } catch (BusinessException e) {
            // 다른 연결이 끝내는 중이면 RUNNING_TRACK_UNAVAILABLE이다 — 앱이 다시 누르게 안내한다(D-82)
            sendError(session, e.getErrorCode(), envelope.event());
            return;
        }
        // 다 뛰었다고 보고 눌렀는데 서버가 인정하지 않았다 — 확정하지 않았으니 ack 대신 남은 거리를 알린다.
        // 클라는 로컬 트랙을 지우지 않고 계속 뛰거나, 그래도 끝내려면 forced=true로 다시 보낸다
        if (!result.finished()) {
            send(session, RunningMessageType.RUNNING_GOAL_PENDING.message(
                    new RunningGoalPendingPayload(result.remainingMeters())));
            return;
        }
        // 시작 표시는 지우지 않는다 — 지우면 ack를 놓친 앱의 재전송이 RUNNING_NOT_STARTED로 걸려
        // 로컬 트랙을 영영 못 지운다. 멱등은 유스케이스가 책임진다
        send(session, RunningMessageType.RUNNING_FINISHED.message());
    }

    // 일시정지 · 재개 — 상대 화면 표시용이라 ack가 없고 data를 보지 않는다(api-spec 5-D).
    // 기록 계산은 이 신호가 아니라 좌표의 pauseSegment로 한다. 변경기가 실패를 삼켜 ERROR도 나가지 않는다
    private void handleLiveStatus(WebSocketSession session, WebSocketEnvelope envelope,
                                  LiveRunningStatus status) throws IOException {
        Long startedRoomId = (Long) session.getAttributes().get(RUNNING_ROOM_ID);
        // 좌표 배치와 같은 규칙 — 대기 입장만 한 연결도 시작 표시가 없다(D-119 3)
        if (startedRoomId == null) {
            sendError(session, RunningWebSocketErrorCode.RUNNING_NOT_STARTED, envelope.event());
            return;
        }
        changeLiveRunningStatusUsecase.handle(new ChangeLiveRunningStatusCommand(
                userId(session).value(), startedRoomId,
                (Integer) session.getAttributes().get(TARGET_DISTANCE_METERS), status));
    }

    private static List<TrackPoint> toTrackPoints(RunningLocationUpdateRequest request) {
        return request.locations().stream()
                .map(location -> new TrackPoint(
                        location.sequence(),
                        location.latitude(),
                        location.longitude(),
                        location.altitudeMeters(),
                        location.accuracyMeters(),
                        location.speedMetersPerSecond(),
                        location.headingDegrees(),
                        location.cadenceSpm(),
                        location.currentPaceSecondsPerKm(),
                        location.recordedAt(),
                        location.pauseSegment()))
                .toList();
    }

    private void sendError(WebSocketSession session, RunningWebSocketErrorCode errorCode, String sourceType)
            throws IOException {
        send(session, RunningMessageType.ERROR.message(ErrorPayload.of(errorCode, sourceType)));
    }

    private void sendError(WebSocketSession session, ErrorCode errorCode, String sourceType) throws IOException {
        send(session, RunningMessageType.ERROR.message(ErrorPayload.of(errorCode, sourceType)));
    }

    private void send(WebSocketSession session, WebSocketEnvelope envelope) throws IOException {
        WebSocketSession outbound = outbound(session);
        try {
            outbound.sendMessage(new TextMessage(jsonMapper.writeValueAsString(envelope)));
        } catch (SessionLimitExceededException e) {
            // 한도를 넘기면 래퍼는 전송만 막고 소켓은 열어 둔다 — 닫아야 앱이 다시 붙어 복구한다
            outbound.close(e.getStatus());
        }
    }

    // 한 소켓에 쓰는 주체가 여럿이 된다(3단계의 방 채널 통지) — 모든 전송을 이 래퍼 하나로 모은다
    private WebSocketSession outbound(WebSocketSession session) {
        return (WebSocketSession) session.getAttributes().computeIfAbsent(OUTBOUND,
                key -> new ConcurrentWebSocketSessionDecorator(session,
                        (int) properties.sendTimeLimit().toMillis(),
                        (int) properties.sendBufferSizeLimit().toBytes()));
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("[러닝] WebSocket 전송 오류 - userId={}", userId(session), exception);
    }

    // 연결 끊김은 방 나가기가 아니다 — 참가 행은 건드리지 않는다. 연결표 · 명부에서만 뺀다.
    // 갈아타기로 닫힌 연결은 이미 빠져 아무것도 하지 않는다(D-118 2)
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        removeRunningSessionUsecase.handle(new RemoveRunningSessionCommand(
                userId(session).value(), (RunningConnection) session.getAttributes().get(CONNECTION),
                (Long) session.getAttributes().get(RUNNING_ROOM_ID),
                (Integer) session.getAttributes().get(TARGET_DISTANCE_METERS)));
        log.info("[러닝] WebSocket 종료 - userId={}, status={}", userId(session), status);
    }

    private static void remember(WebSocketSession session, StartRunningResult result) {
        session.getAttributes().put(RUNNING_ROOM_ID, result.runningRoomId());
        if (result.targetDistanceMeters() == null) {
            session.getAttributes().remove(TARGET_DISTANCE_METERS);
            return;
        }
        session.getAttributes().put(TARGET_DISTANCE_METERS, result.targetDistanceMeters());
    }

    // 등록 시각은 이 소켓이 처음 RUNNING_WAIT · RUNNING_START를 통과한 때다 — 다른 인스턴스의 늦은 통지와 견준다(D-118 3)
    private RunningConnection connection(WebSocketSession session) {
        return (RunningConnection) session.getAttributes().computeIfAbsent(CONNECTION,
                key -> new WebSocketRunningConnection(outbound(session), jsonMapper, Instant.now()));
    }

    private UserId userId(WebSocketSession session) {
        return (UserId) session.getAttributes().get(JwtHandshakeInterceptor.USER_ID);
    }
}
