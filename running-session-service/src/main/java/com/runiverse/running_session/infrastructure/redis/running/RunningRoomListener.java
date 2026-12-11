package com.runiverse.running_session.infrastructure.redis.running;

import com.runiverse.running_session.application.running.command.combo.BroadcastRunningComboCommand;
import com.runiverse.running_session.application.running.command.members.BroadcastRunningMembersCommand;
import com.runiverse.running_session.application.running.command.progress.BroadcastRunningProgressCommand;
import com.runiverse.running_session.application.running.command.ready.BroadcastRunningReadyCommand;
import com.runiverse.running_session.application.running.command.session.CloseAccountConnectionCommand;
import com.runiverse.running_session.application.running.command.session.CloseSupersededSessionCommand;
import com.runiverse.running_session.application.running.port.in.BroadcastRunningComboUsecase;
import com.runiverse.running_session.application.running.port.in.BroadcastRunningMembersUsecase;
import com.runiverse.running_session.application.running.port.in.BroadcastRunningProgressUsecase;
import com.runiverse.running_session.application.running.port.in.BroadcastRunningReadyUsecase;
import com.runiverse.running_session.application.running.port.in.CloseAccountConnectionUsecase;
import com.runiverse.running_session.application.running.port.in.CloseSupersededSessionUsecase;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

// 러닝 방 채널 메시지를 종류에 따라 두 줄로 나눠 처리한다(D-87, 메인과 같다).
// 컨테이너가 받은 스레드(Lettuce 이벤트 루프)에서 부른다 — 여기서는 읽고 줄에 넣기만 한다.
// 넣기는 줄이 꽉 차도 기다리지 않고 버림 처리로 끝나 받기를 막지 않는다
@Slf4j
@Component
public class RunningRoomListener implements MessageListener {

    private final JsonMapper jsonMapper;
    private final CloseSupersededSessionUsecase closeSupersededSessionUsecase;
    private final BroadcastRunningProgressUsecase broadcastRunningProgressUsecase;
    private final BroadcastRunningComboUsecase broadcastRunningComboUsecase;
    private final BroadcastRunningReadyUsecase broadcastRunningReadyUsecase;
    private final BroadcastRunningMembersUsecase broadcastRunningMembersUsecase;
    private final CloseAccountConnectionUsecase closeAccountConnectionUsecase;
    private final Executor replaceableExecutor;
    private final Executor controlExecutor;

    // Lombok 생성자는 필드의 @Qualifier를 옮기지 않는다 — 실행기는 기본 후보가 아니라 이름으로만 받는다.
    // 갈아타기 유스케이스는 늦게 받는다 — 닫기 전에 명부에서 빼므로(D-118 2)
    // 유스케이스 → 명부 → 구독기 → 이 리스너 → 유스케이스로 고리가 진다. 첫 메시지 때 실제 빈을 찾는다
    public RunningRoomListener(JsonMapper jsonMapper,
                               @Lazy CloseSupersededSessionUsecase closeSupersededSessionUsecase,
                               BroadcastRunningProgressUsecase broadcastRunningProgressUsecase,
                               BroadcastRunningComboUsecase broadcastRunningComboUsecase,
                               BroadcastRunningReadyUsecase broadcastRunningReadyUsecase,
                               BroadcastRunningMembersUsecase broadcastRunningMembersUsecase,
                               @Lazy CloseAccountConnectionUsecase closeAccountConnectionUsecase,
                               @Qualifier("runningRoomListenerExecutor") Executor replaceableExecutor,
                               @Qualifier("runningRoomControlExecutor") Executor controlExecutor) {
        this.jsonMapper = jsonMapper;
        this.closeSupersededSessionUsecase = closeSupersededSessionUsecase;
        this.broadcastRunningProgressUsecase = broadcastRunningProgressUsecase;
        this.broadcastRunningComboUsecase = broadcastRunningComboUsecase;
        this.broadcastRunningReadyUsecase = broadcastRunningReadyUsecase;
        this.broadcastRunningMembersUsecase = broadcastRunningMembersUsecase;
        this.closeAccountConnectionUsecase = closeAccountConnectionUsecase;
        this.replaceableExecutor = replaceableExecutor;
        this.controlExecutor = controlExecutor;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
        // 버림 로그에 싣는 값이다 — 채널 이름이 어긋나도 처리는 막지 않는다
        Long roomId = RunningChannel.roomIdOf(channel).orElse(null);
        try {
            RunningRoomMessage envelope = jsonMapper.readValue(message.getBody(), RunningRoomMessage.class);
            if (envelope == null || envelope.type() == null) {
                log.error("[러닝] 방 채널 메시지 파싱 실패: 종류 없음 - channel={}", channel);
                return;
            }
            switch (envelope.type()) {
                case SUPERSEDE -> routeSupersede(roomId, envelope.data());
                case PROGRESS -> routeProgress(roomId, envelope.data());
                case COMBO -> routeCombo(roomId, envelope.data());
                case READY -> routeReady(roomId, envelope.data());
                case MEMBERS -> routeMembers(roomId, envelope.data());
                case ACCOUNT_CLOSE -> routeAccountClose(roomId, envelope.data());
            }
        } catch (JacksonException | IllegalArgumentException e) {
            // 깨진 메시지 한 건 때문에 이후 수신이 막히면 안 된다
            log.error("[러닝] 방 채널 메시지 파싱 실패: 메시지 형식 불일치 - channel={}", channel, e);
        }
    }

    // 다시 붙은 사람의 옛 소켓 닫기 — 한 번뿐이다. 놓치면 옛 연결이 idle timeout까지 남는다(D-87)
    private void routeSupersede(Long roomId, Object data) {
        RunningSupersedeMessage payload = jsonMapper.convertValue(data, RunningSupersedeMessage.class);
        controlExecutor.execute(new RunningRoomTask("supersede", roomId, () -> closeSupersededSessionUsecase.handle(
                new CloseSupersededSessionCommand(
                        payload.userId(), payload.winnerSessionId(), payload.winnerRegisteredAt()))));
    }

    // 진행 — FINISHED만 다시 오지 않는다(끝난 사람은 배치를 보내지 않는다).
    // 일시정지 · 끊김도 한 번이지만 재개 · 다시 붙기 뒤 첫 배치가 덮어쓴다
    private void routeProgress(Long roomId, Object data) {
        ProgressMessage payload = jsonMapper.convertValue(data, ProgressMessage.class);
        boolean finished = payload.status() == LiveRunningStatus.FINISHED;
        Runnable work = () -> broadcastRunningProgressUsecase.handle(
                new BroadcastRunningProgressCommand(payload.runningRoomId(), payload.toProgress()));
        if (finished) {
            controlExecutor.execute(new RunningRoomTask("finished", roomId, work));
            return;
        }
        replaceableExecutor.execute(new RunningRoomTask("progress", roomId, work));
    }

    // 콤보 — 다음 판정이 방 전체 상태를 통째로 다시 나르므로 큰 줄이다(D-87)
    private void routeCombo(Long roomId, Object data) {
        ComboMessage payload = jsonMapper.convertValue(data, ComboMessage.class);
        replaceableExecutor.execute(new RunningRoomTask("combo", roomId, () -> broadcastRunningComboUsecase.handle(
                new BroadcastRunningComboCommand(payload.runningRoomId(), payload.toUpdate()))));
    }

    // 곧 시작 통지 — 예약이 한 번만 낸다. 버리면 앱은 시작 시각까지 카운트다운 없이 기다린다
    private void routeReady(Long roomId, Object data) {
        ReadyMessage payload = jsonMapper.convertValue(data, ReadyMessage.class);
        controlExecutor.execute(new RunningRoomTask("ready", roomId, () -> broadcastRunningReadyUsecase.handle(
                new BroadcastRunningReadyCommand(payload.runningRoomId(), payload.scheduledStartAt()))));
    }

    // 멤버 변화는 버려도 되는 진행이 아니다 — 대기 화면이 나간 사람을 계속 보여 준다. 시작 통지와 같은 줄로 보낸다
    private void routeMembers(Long roomId, Object data) {
        MembersMessage payload = jsonMapper.convertValue(data, MembersMessage.class);
        controlExecutor.execute(new RunningRoomTask("members", roomId, () -> broadcastRunningMembersUsecase.handle(
                new BroadcastRunningMembersCommand(payload.runningRoomId()))));
    }

    // 탈퇴한 사용자의 연결 닫기 — 한 번뿐이다. 놓치면 그 연결이 유휴 시간 제한까지 남는다.
    // 연결 닫기는 명부를 거쳐 이 리스너로 고리가 지므로 갈아타기처럼 늦게 받는다
    private void routeAccountClose(Long roomId, Object data) {
        AccountCloseMessage payload = jsonMapper.convertValue(data, AccountCloseMessage.class);
        controlExecutor.execute(new RunningRoomTask("account-close", roomId, () -> closeAccountConnectionUsecase.handle(
                new CloseAccountConnectionCommand(payload.userId()))));
    }
}
