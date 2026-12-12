package com.runiverse.running_service.infrastructure.redis.running;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

@Configuration
public class RunningChannelConfig {

    // 매칭 · 알림 · 예약 채널
    @Bean
    @Primary
    public RedisMessageListenerContainer runningChannelContainer(RedisConnectionFactory factory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        // redis 주소 비번을 이 factory에서 받아서 쓰라는 의미이다.
        container.setConnectionFactory(factory);
        return container;
    }
}
