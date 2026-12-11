package com.runiverse.running_session.infrastructure.redis.scheduling;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

// 러닝 방 채널과 달리 붙었다 떨어졌다 하지 않는다 — 뜰 때 한 번 붙는다.
// 받은 스레드(Lettuce 이벤트 루프)에서 바로 돈다 — 리스너는 타이머만 걸어 가볍다
@Configuration
@RequiredArgsConstructor
public class ScheduleChannelConfig {

    private final RedisMessageListenerContainer runningRoomChannelContainer;
    private final ScheduledJobListener scheduledJobListener;

    @PostConstruct
    void subscribe() {
        runningRoomChannelContainer.addMessageListener(
                scheduledJobListener, new ChannelTopic(ScheduleChannel.JOB));
    }
}
