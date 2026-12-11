package com.runiverse.running_service.infrastructure.redis.running;

import com.runiverse.running_service.application.running.exception.RunningTrackUnavailableException;
import com.runiverse.running_service.application.running.port.out.FinishLeasePort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.infrastructure.redis.RedisKey;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class FinishLeaseRedisAdapter implements FinishLeasePort {

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = releaseScript();
    private final StringRedisTemplate redisTemplate;
    private final FinishLeaseProperties properties;

    // SET NX PX — 다른 인스턴스로 다시 붙은 연결의 끝내기도 같은 키를 본다.
    // TTL은 봉인 중 프로세스가 죽었을 때만 쓰인다 — 정상 경로는 지휘자의 finally가 지운다
    @Override
    public Optional<String> tryAcquire(Long runningRoomId, UserId userId) {
        String token = UUID.randomUUID().toString();
        Boolean acquired;
        try {
            acquired = redisTemplate.opsForValue()
                    .setIfAbsent(key(runningRoomId, userId), token, properties.ttl());
        } catch (RuntimeException e) {
            // 끝내기의 첫 Redis 호출이다 — 트랙 읽기(RunningTrackRedisAdapter)와 같은 저장소 장애로 바꾼다.
            // 그대로 올리면 RUNNING_FINISH는 INTERNAL_SERVER_ERROR, 러닝 중 탈퇴는 500이 된다 — 트랙 장애와 같은 코드라야
            // 앱이 저장소 문제로 안내하고(다시 누르게 한다), 탈퇴는 503으로 잠시 뒤 다시 시도하게 한다
            log.error("[러닝] 끝내기 임대 잡기 실패: Redis 오류 - roomId={}, userId={}", runningRoomId, userId.value(), e);
            throw new RunningTrackUnavailableException();
        }
        return Boolean.TRUE.equals(acquired) ? Optional.of(token) : Optional.empty();
    }

    // 확인과 삭제를 한 번에 한다 — 나눠 하면 그 사이 TTL이 지나 남이 잡은 임대를 지울 수 있다
    @Override
    public void release(Long runningRoomId, UserId userId, String token) {
        redisTemplate.execute(RELEASE_SCRIPT, List.of(key(runningRoomId, userId)), token);
    }

    private static String key(Long runningRoomId, UserId userId) {
        return RedisKey.RUNNING_FINISH_LEASE.of(String.valueOf(runningRoomId), userId.value().toString());
    }

    private static DefaultRedisScript<Long> releaseScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(
                new ClassPathResource("scripts/release_finish_lease.lua")));
        script.setResultType(Long.class);
        return script;
    }
}
