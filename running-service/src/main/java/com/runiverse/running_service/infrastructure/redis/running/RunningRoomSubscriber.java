package com.runiverse.running_service.infrastructure.redis.running;

import com.runiverse.running_service.application.running.exception.RunningSessionUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;

// 이 인스턴스가 참가자를 들고 있는 방만 구독한다 — 러닝 방 전용 컨테이너(상한 있는 실행기)에 붙는다(F7)
@Slf4j
@Component
public class RunningRoomSubscriber {

    private final RedisMessageListenerContainer runningRoomChannelContainer;
    private final RunningRoomListener runningRoomListener;

    // 생성자를 직접 쓴다 — 공용 컨테이너(runningChannelContainer)가 @Primary라 이름만 맞춰서는 이쪽이 주입되지 않고,
    // lombok.config가 없어 필드의 @Qualifier는 @RequiredArgsConstructor 생성자로 옮겨지지 않는다
    public RunningRoomSubscriber(
            @Qualifier("runningRoomChannelContainer") RedisMessageListenerContainer runningRoomChannelContainer,
            RunningRoomListener runningRoomListener) {
        this.runningRoomChannelContainer = runningRoomChannelContainer;
        this.runningRoomListener = runningRoomListener;
    }

    public void subscribe(Long runningRoomId) {
        try {
            runningRoomChannelContainer.addMessageListener(
                    runningRoomListener, new ChannelTopic(RunningChannel.room(runningRoomId)));
        } catch (RuntimeException e) {
            log.error("[러닝] 방 채널 구독 실패: Redis 오류 - roomId={}", runningRoomId, e);
            throw new RunningSessionUnavailableException();
        }
        log.debug("[러닝] 방 채널 구독 성공 - roomId={}", runningRoomId);
    }

    public void unsubscribe(Long runningRoomId) {
        runningRoomChannelContainer.removeMessageListener(
                runningRoomListener, new ChannelTopic(RunningChannel.room(runningRoomId)));
        log.debug("[러닝] 방 채널 구독 해제 성공 - roomId={}", runningRoomId);
    }
}
