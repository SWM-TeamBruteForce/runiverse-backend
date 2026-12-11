package com.runiverse.running_session.infrastructure.redis.running;

import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.port.out.PublishSupersedePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class RunningSupersedeRedisAdapter implements PublishSupersedePort {

    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;

    @Override
    public void publish(UUID userId, Long runningRoomId, String winnerSessionId, Instant winnerRegisteredAt) {
        RunningRoomMessage envelope = new RunningRoomMessage(RunningRoomMessageType.SUPERSEDE,
                new RunningSupersedeMessage(userId, winnerSessionId, winnerRegisteredAt));
        try {
            redisTemplate.convertAndSend(
                    RunningChannel.room(runningRoomId), jsonMapper.writeValueAsString(envelope));
        } catch (RuntimeException e) {
            // Redis가 닿지 않으면 다음 단계의 진행 · 상태도 못 쓴다 — 여기서 끊고 앱의 재시도를 기다린다(메인과 같다)
            log.error("[러닝] 이전 세션 종료 통지 발행 실패: Redis 오류 - roomId={}, userId={}", runningRoomId, userId, e);
            throw new RunningSessionUnavailableException();
        }
    }
}
