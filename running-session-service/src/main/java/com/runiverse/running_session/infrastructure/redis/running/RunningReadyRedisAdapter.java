package com.runiverse.running_session.infrastructure.redis.running;

import com.runiverse.running_session.application.running.port.out.PublishRunningReadyPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;

@Slf4j
@Component
@RequiredArgsConstructor
public class RunningReadyRedisAdapter implements PublishRunningReadyPort {

    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;

    @Override
    public void publish(Long runningRoomId, LocalDateTime scheduledStartAt) {
        RunningRoomMessage envelope = new RunningRoomMessage(
                RunningRoomMessageType.READY, new ReadyMessage(runningRoomId, scheduledStartAt));
        try {
            redisTemplate.convertAndSend(
                    RunningChannel.room(runningRoomId), jsonMapper.writeValueAsString(envelope));
        } catch (RuntimeException e) {
            // 던지지 않는다 — 되돌려 다시 실행해도 이미 늦은 통지다. 앱은 통지 없이도 시작 시각에 시작한다(api-spec 5-C)
            log.error("[러닝] 시작 통지 발행 실패: Redis 오류 - roomId={}", runningRoomId, e);
        }
    }
}
