package com.runiverse.running_service.infrastructure.redis.running;

import com.runiverse.running_service.application.running.command.combo.BroadcastRunningComboCommand;
import com.runiverse.running_service.application.running.command.progress.BroadcastRunningProgressCommand;
import com.runiverse.running_service.application.running.command.session.CloseSupersededSessionCommand;
import com.runiverse.running_service.application.running.port.in.BroadcastRunningComboUsecase;
import com.runiverse.running_service.application.running.port.in.BroadcastRunningProgressUsecase;
import com.runiverse.running_service.application.running.port.in.CloseSupersededSessionUsecase;
import com.runiverse.running_service.application.running.port.out.LiveRunningStatus;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

// 러닝 방 채널 메시지를 종류에 따라 두 줄로 나눠 처리한다(D-87).
// 컨테이너가 받은 스레드(Lettuce 이벤트 루프)에서 부른다 — 여기서는 읽고 줄에 넣기만 한다.
// 넣기는 줄이 꽉 차도 기다리지 않고 버림 처리로 끝나 받기를 막지 않는다
@Slf4j
@Component
public class RunningRoomListener implements MessageListener {

    private final JsonMapper jsonMapper;
    private final CloseSupersededSessionUsecase closeSupersededSessionUsecase;
    private final BroadcastRunningProgressUsecase broadcastRunningProgressUsecase;
    private final BroadcastRunningComboUsecase broadcastRunningComboUsecase;
    private final Executor replaceableExecutor;
    private final Executor controlExecutor;

    // Lombok 생성자는 필드의 @Qualifier를 옮기지 않는다 — 두 실행기 모두 기본 후보가 아니라 이름으로만 받는다
    public RunningRoomListener(JsonMapper jsonMapper,
                               CloseSupersededSessionUsecase closeSupersededSessionUsecase,
                               BroadcastRunningProgressUsecase broadcastRunningProgressUsecase,
                               BroadcastRunningComboUsecase broadcastRunningComboUsecase,
                               @Qualifier("runningRoomListenerExecutor") Executor replaceableExecutor,
                               @Qualifier("runningRoomControlExecutor") Executor controlExecutor) {
        this.jsonMapper = jsonMapper;
        this.closeSupersededSessionUsecase = closeSupersededSessionUsecase;
        this.broadcastRunningProgressUsecase = broadcastRunningProgressUsecase;
        this.broadcastRunningComboUsecase = broadcastRunningComboUsecase;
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
            }
        } catch (JacksonException | IllegalArgumentException e) {
            // 깨진 메시지 한 건 때문에 이후 수신이 막히면 안 된다
            log.error("[러닝] 방 채널 메시지 파싱 실패: 메시지 형식 불일치 - channel={}", channel, e);
        }
    }

    // 다시 붙은 사람의 옛 소켓 닫기 — 한 번뿐이다. 놓치면 옛 서버가 idle timeout 뒤 가짜 끊김을 퍼뜨린다
    private void routeSupersede(Long roomId, Object data) {
        RunningSupersedeMessage payload = jsonMapper.convertValue(data, RunningSupersedeMessage.class);
        controlExecutor.execute(new RunningRoomTask("supersede", roomId, () -> closeSupersededSessionUsecase.handle(
                new CloseSupersededSessionCommand(payload.userId(), payload.winnerSessionId()))));
    }

    // 진행 — FINISHED만 다시 오지 않는다(끝난 사람은 배치를 보내지 않는다).
    // 일시정지·끊김도 한 번이지만 재개·다시 붙기 뒤 첫 배치가 덮어쓴다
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

    // 콤보 — 방 전체 관계를 통째로 실어 다음 판정이 덮어쓴다
    private void routeCombo(Long roomId, Object data) {
        ComboMessage payload = jsonMapper.convertValue(data, ComboMessage.class);
        replaceableExecutor.execute(new RunningRoomTask("combo", roomId, () -> broadcastRunningComboUsecase.handle(
                new BroadcastRunningComboCommand(payload.runningRoomId(), payload.toUpdate()))));
    }
}
