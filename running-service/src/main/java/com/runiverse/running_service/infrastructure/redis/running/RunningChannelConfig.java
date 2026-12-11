package com.runiverse.running_service.infrastructure.redis.running;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@RequiredArgsConstructor
public class RunningChannelConfig {

    public static final String QUEUE = "runiverse.running.room.queue";

    // 매칭 · 알림 · 예약 채널 — 메시지가 적다. 러닝 방 메시지가 몰려도 밀리지 않게 러닝 방과 컨테이너를 나눈다(F7).
    // 같은 타입 빈이 둘이라 이름을 몰라도 이쪽으로 가게 한다
    @Bean
    @Primary
    public RedisMessageListenerContainer runningChannelContainer(RedisConnectionFactory factory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        // redis 주소 비번을 이 factory에서 받아서 쓰라는 의미이다.
        container.setConnectionFactory(factory);
        return container;
    }

    // 러닝 방 채널(running:room:*) 전용 — 구독은 방 단위로 런타임에 붙는다(RunningRoomSubscriber).
    // 받은 스레드(Lettuce 이벤트 루프)에서 리스너를 바로 부른다 — 리스너가 메시지 종류를 보고 두 줄 중 하나에 넣는다(D-87).
    // 컨테이너가 실행기 하나에 넘기면 버리는 쪽은 감싼 일만 받아 무엇을 버리는지 가를 수 없다
    @Bean
    public RedisMessageListenerContainer runningRoomChannelContainer(RedisConnectionFactory factory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(factory);
        container.setTaskExecutor(new SyncTaskExecutor());
        return container;
    }

    // 큰 줄 — 다음 배치가 덮어쓰는 메시지(진행·콤보·일시정지·재개·끊김). 꽉 차면 버리고 WARN.
    // 이름으로만 쓰이게 둔다 — 실행기를 모두 주입받는 설정이 이 풀에 매이지 않게(AsyncConfig와 같다)
    @Bean(defaultCandidate = false)
    public ThreadPoolTaskExecutor runningRoomListenerExecutor(RunningRoomListenerProperties properties,
                                                             MeterRegistry meterRegistry) {
        return executor(RunningRoomLane.REPLACEABLE, properties.threads(), properties.queueCapacity(),
                meterRegistry);
    }

    // 작은 줄 — 다시 오지 않는 메시지(FINISHED·SUPERSEDE). 러너당 몇 번이라 평소엔 비어 있고,
    // 큰 줄이 꽉 차도 따로 돈다. 여기마저 차면 버리고 ERROR — 받는 스레드가 대신 돌면 구독이 끊긴다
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
