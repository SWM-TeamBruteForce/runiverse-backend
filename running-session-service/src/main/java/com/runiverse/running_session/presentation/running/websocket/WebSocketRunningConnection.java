package com.runiverse.running_session.presentation.running.websocket;

import com.runiverse.running_session.application.running.port.out.RunningComboPeer;
import com.runiverse.running_session.application.running.port.out.RunningConnection;
import com.runiverse.running_session.application.running.port.out.RunningProgress;
import com.runiverse.running_session.application.running.port.out.RunningReadyNotice;
import com.runiverse.running_session.application.running.query.waiting.GetRunningWaitingResult;
import com.runiverse.running_session.presentation.running.websocket.message.RunningComboUpdatedPayload;
import com.runiverse.running_session.presentation.running.websocket.message.RunningMessageType;
import com.runiverse.running_session.presentation.running.websocket.message.RunningProgressPayload;
import com.runiverse.running_session.presentation.running.websocket.message.RunningReadyPayload;
import com.runiverse.running_session.presentation.running.websocket.message.RunningWaitingPayload;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

// 연결 하나에 하나만 만들어 소켓 속성에 둔다 — 연결표의 값 비교(remove)가 같은 객체를 보게 한다.
// session은 전송을 한 줄로 세우는 래퍼다(RunningWebSocketHandler.outbound)
@Slf4j
public final class WebSocketRunningConnection implements RunningConnection {

    // 이 코드를 받은 앱은 다시 붙지 않는다(메인과 같다)
    static final CloseStatus SUPERSEDED = new CloseStatus(4001, "다른 연결이 이어받았습니다.");

    private final WebSocketSession session;
    private final JsonMapper jsonMapper;
    private final Instant registeredAt;

    public WebSocketRunningConnection(WebSocketSession session, JsonMapper jsonMapper, Instant registeredAt) {
        this.session = session;
        this.jsonMapper = jsonMapper;
        this.registeredAt = registeredAt;
    }

    @Override
    public String id() {
        return session.getId();
    }

    @Override
    public Instant registeredAt() {
        return registeredAt;
    }

    @Override
    public void closeSuperseded() {
        try {
            session.close(SUPERSEDED);
        } catch (IOException e) {
            log.warn("[러닝] 밀려난 연결 종료 실패: 소켓 오류 - sessionId={}", session.getId(), e);
        }
    }

    @Override
    public void closeForAccountDeletion() {
        try {
            session.close(CloseStatus.NORMAL);
        } catch (IOException e) {
            log.warn("[러닝] 탈퇴 사용자 연결 종료 실패: 소켓 오류 - sessionId={}", session.getId(), e);
        }
    }

    @Override
    public void sendProgress(RunningProgress progress) {
        try {
            session.sendMessage(new TextMessage(jsonMapper.writeValueAsString(
                    RunningMessageType.RUNNING_PROGRESS_UPDATED.message(RunningProgressPayload.from(progress)))));
        } catch (SessionLimitExceededException e) {
            closeUnreliable(e);
        } catch (IOException | RuntimeException e) {
            // 한 명에게 못 보냈다고 나머지 참가자의 브로드캐스트가 멈추면 안 된다
            log.warn("[러닝] 진행 통지 전송 실패: 소켓 오류 - sessionId={}", session.getId(), e);
        }
    }

    @Override
    public void sendCombo(List<RunningComboPeer> peers) {
        try {
            session.sendMessage(new TextMessage(jsonMapper.writeValueAsString(
                    RunningMessageType.RUNNING_COMBO_UPDATED.message(RunningComboUpdatedPayload.from(peers)))));
        } catch (SessionLimitExceededException e) {
            closeUnreliable(e);
        } catch (IOException | RuntimeException e) {
            // 한 명에게 못 보냈다고 나머지 참가자의 브로드캐스트가 멈추면 안 된다
            log.warn("[러닝] 콤보 통지 전송 실패: 소켓 오류 - sessionId={}", session.getId(), e);
        }
    }

    @Override
    public void sendReady(RunningReadyNotice notice) {
        try {
            session.sendMessage(new TextMessage(jsonMapper.writeValueAsString(
                    RunningMessageType.RUNNING_READY.message(RunningReadyPayload.from(notice)))));
        } catch (SessionLimitExceededException e) {
            closeUnreliable(e);
        } catch (IOException | RuntimeException e) {
            // 한 명에게 못 보냈다고 나머지 참가자에게 못 가면 안 된다 — 앱은 시작 시각에 스스로 시작한다
            log.warn("[러닝] 시작 통지 전송 실패: 소켓 오류 - sessionId={}", session.getId(), e);
        }
    }

    @Override
    public void sendMembers(GetRunningWaitingResult members) {
        try {
            session.sendMessage(new TextMessage(jsonMapper.writeValueAsString(
                    RunningMessageType.RUNNING_MEMBERS_UPDATED.message(RunningWaitingPayload.from(members)))));
        } catch (SessionLimitExceededException e) {
            closeUnreliable(e);
        } catch (IOException | RuntimeException e) {
            // 한 명에게 못 보냈다고 나머지 참가자에게 못 가면 안 된다 — 다음 대기 입장 · 시작 ack에서 목록을 다시 받는다
            log.warn("[러닝] 대기 멤버 변화 전송 실패: 소켓 오류 - sessionId={}", session.getId(), e);
        }
    }

    // 전송이 한도를 넘겨 밀렸다 — 래퍼가 이후 전송을 조용히 버리므로 닫아서 다시 붙게 한다(메인과 같다)
    private void closeUnreliable(SessionLimitExceededException e) {
        log.warn("[러닝] 연결 종료: 전송 한도 초과 - sessionId={}", session.getId());
        try {
            session.close(e.getStatus());
        } catch (IOException closeFailure) {
            log.error("[러닝] 연결 종료 실패: 소켓 오류 - sessionId={}", session.getId(), closeFailure);
        }
    }
}
