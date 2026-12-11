package com.runiverse.running_session.infrastructure.redis.running;

import com.runiverse.running_session.application.running.port.out.PublishAccountConnectionClosePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class RunningAccountCloseRedisAdapter implements PublishAccountConnectionClosePort {

    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;

    // 커밋 뒤에 부른다 — 정리는 이미 확정됐으니 던지지 않는다. 놓치면 그 연결은 유휴 시간 제한까지 남지만
    // 남은 참가가 없어 할 수 있는 일이 없다
    @Override
    public void publish(Long runningRoomId, UUID userId) {
        RunningRoomMessage envelope = new RunningRoomMessage(RunningRoomMessageType.ACCOUNT_CLOSE,
                new AccountCloseMessage(userId));
        try {
            redisTemplate.convertAndSend(RunningChannel.room(runningRoomId), jsonMapper.writeValueAsString(envelope));
        } catch (RuntimeException e) {
            log.error("[러닝] 탈퇴 사용자 연결 닫기 발행 실패: Redis 오류 - roomId={}, userId={}",
                    runningRoomId, userId, e);
        }
    }
}
