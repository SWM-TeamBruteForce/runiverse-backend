package com.runiverse.running_session.infrastructure.redis.running;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

// 메인의 러닝 방 채널 구조를 그대로 옮긴다(F7, D-66 · D-87) — B2가 A′와 같은 처리 구조로 재야 한다(D-95).
// 세션에는 매칭 · 알림 채널이 없어 컨테이너는 러닝 방 것 하나다
@Configuration
public class RunningChannelConfig {

    public static final String QUEUE = "runiverse.running.room.queue";

    // 구독은 방 단위로 런타임에 붙는다(RunningRoomSubscriber).
    // 받은 스레드(Lettuce 이벤트 루프)에서 리스너를 바로 부른다 — 리스너가 메시지 종류를 보고 줄에 넣는다(D-87)
    @Bean
    public RedisMessageListenerContainer runningRoomChannelContainer(RedisConnectionFactory factory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        container.setTaskExecutor(new SyncTaskExecutor());
        return container;
    }

    // 큰 줄 — 다음 배치가 덮어쓰는 메시지(진행 · 일시정지 · 재개 · 끊김). 꽉 차면 버리고 WARN.
    // 이름으로만 쓰이게 둔다 — 실행기를 모두 주입받는 설정이 이 풀에 매이지 않게(메인과 같다)
    @Bean(defaultCandidate = false)
    public ThreadPoolTaskExecutor runningRoomListenerExecutor(RunningRoomListenerProperties properties,
                                                             MeterRegistry meterRegistry) {
        return executor(RunningRoomLane.REPLACEABLE, properties.threads(), properties.queueCapacity(),
                meterRegistry);
    }

    // 작은 줄 — 다시 오지 않는 메시지(FINISHED · SUPERSEDE). 평소엔 비어 있다.
    // 여기마저 차면 버리고 ERROR — 받는 스레드가 대신 돌면 구독이 끊긴다.
    @Bean(defaultCandidate = false)
    public ThreadPoolTaskExecutor runningRoomControlExecutor(RunningRoomListenerProperties properties,
                                                            MeterRegistry meterRegistry) {
        return executor(RunningRoomLane.CONTROL, properties.controlThreads(), properties.controlQueueCapacity(),
                meterRegistry);
    }

    private static ThreadPoolTaskExecutor executor(RunningRoomLane lane, int threads, int queueCapacity,
                                                   MeterRegistry meterRegistry) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(threads);
        executor.setMaxPoolSize(threads);
        executor.setQueueCapacity(queueCapacity);
        executor.setThreadNamePrefix(lane.threadNamePrefix());
        executor.setRejectedExecutionHandler(new RunningRoomMessageDropHandler(lane, queueCapacity, meterRegistry));
        // 터지기 전에 보이게 지금 대기 줄 길이를 낸다 — 버림 카운터는 이미 터진 뒤다
        Gauge.builder(QUEUE, executor, ThreadPoolTaskExecutor::getQueueSize)
                .tag("lane", lane.tag())
                .register(meterRegistry);
        return executor;
    }
}
