package com.runiverse.running_service.infrastructure.redis.match;

import com.runiverse.running_service.application.match.port.out.MatchCooldownPort;
import com.runiverse.running_service.application.running.port.out.StartMatchCooldownPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.infrastructure.redis.RedisKey;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Component
@RequiredArgsConstructor
public class MatchCooldownRedisAdapter implements MatchCooldownPort, StartMatchCooldownPort {

    private static final String COOLDOWN = "cooldown";
    private static final String BLOCKED = "1";
    private static final DefaultRedisScript<Long> EXTEND_SCRIPT = extendScript();
    private final StringRedisTemplate redisTemplate;

    @Override
    public void start(UserId userId, Duration cooldown) {
        redisTemplate.opsForValue().set(key(userId), BLOCKED, cooldown);
    }

    // 남은 길이를 이 서버 시계로 재서 건다 — until()도 이 시계로 해제 시각을 되돌린다.
    // 남은 시간과 비교 · 걸기를 스크립트 하나로 한다 — 나눠 하면 그 사이 다른 쿨다운이 걸려 더 긴 것을 줄일 수 있다.
    // 비교를 Redis 시각(TIME)으로 하지 않는다 — 쓰기 앞의 TIME은 Redis 5 미만에서 스크립트 오류다
    @Override
    public void extendUntil(UserId userId, LocalDateTime until) {
        long remainingMillis = Duration.between(LocalDateTime.now(), until).toMillis();
        if (remainingMillis <= 0) {
            return;
        }
        redisTemplate.execute(EXTEND_SCRIPT, List.of(key(userId)), BLOCKED, String.valueOf(remainingMillis));
    }

    @Override
    public Optional<LocalDateTime> until(UserId userId) {
        // 남은 시간을 그대로 읽는다 — 저장 시각을 따로 담지 않아도 해제 시각이 나온다.
        // 키가 없으면 -2, TTL이 없으면 -1이 오므로 양수일 때만 쿨다운이다
        Long remainingSeconds = redisTemplate.getExpire(key(userId));
        if (remainingSeconds == null || remainingSeconds <= 0) {
            return Optional.empty();
        }
        return Optional.of(LocalDateTime.now().plusSeconds(remainingSeconds));
    }

    private String key(UserId userId) {
        return RedisKey.MATCH.of(COOLDOWN, userId.value().toString());
    }

    private static DefaultRedisScript<Long> extendScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(new ClassPathResource("scripts/extend_match_cooldown.lua")));
        script.setResultType(Long.class);
        return script;
    }
}
