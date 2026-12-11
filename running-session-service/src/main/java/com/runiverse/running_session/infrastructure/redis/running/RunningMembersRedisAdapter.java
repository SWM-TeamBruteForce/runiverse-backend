package com.runiverse.running_session.infrastructure.redis.running;

import com.runiverse.running_session.application.running.port.out.PublishRunningMembersPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Slf4j
@Component
@RequiredArgsConstructor
public class RunningMembersRedisAdapter implements PublishRunningMembersPort {

    private final StringRedisTemplate redisTemplate;
    private final JsonMapper jsonMapper;

    @Override
    public void publish(Long runningRoomId) {
        RunningRoomMessage envelope = new RunningRoomMessage(
                RunningRoomMessageType.MEMBERS, new MembersMessage(runningRoomId));
        try {
            redisTemplate.convertAndSend(
                    RunningChannel.room(runningRoomId), jsonMapper.writeValueAsString(envelope));
        } catch (RuntimeException e) {
            // 던지지 않는다 — 이탈은 이미 커밋됐다. 남은 사람은 다음 대기 입장 · 시작 ack에서 목록을 다시 받는다
            log.error("[러닝] 대기 멤버 변화 발행 실패: Redis 오류 - roomId={}", runningRoomId, e);
        }
    }
}
