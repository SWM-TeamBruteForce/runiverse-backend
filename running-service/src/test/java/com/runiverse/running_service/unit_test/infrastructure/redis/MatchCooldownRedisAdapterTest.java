package com.runiverse.running_service.unit_test.infrastructure.redis;

import com.github.f4b6a3.uuid.UuidCreator;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.infrastructure.redis.match.MatchCooldownRedisAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("매칭 쿨다운 Redis 어댑터 단위 테스트")
class MatchCooldownRedisAdapterTest {

    private static final UUID USER_ID = UuidCreator.getTimeOrderedEpoch();
    private static final String KEY = "match:cooldown:" + USER_ID;

    @Mock
    private StringRedisTemplate redisTemplate;

    private MatchCooldownRedisAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new MatchCooldownRedisAdapter(redisTemplate);
    }

    @Test
    @DisplayName("해제 시각까지 남은 길이(ms)를 키와 함께 스크립트 하나로 보낸다")
    @SuppressWarnings("unchecked")
    void extendsUntilWithRemainingMillis() {
        // given
        LocalDateTime until = LocalDateTime.now().plusMinutes(20);
        ArgumentCaptor<String> remaining = ArgumentCaptor.forClass(String.class);

        // when
        adapter.extendUntil(new UserId(USER_ID), until);

        // then — 부른 사이 흐른 시간만큼 짧을 수 있다
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of(KEY)), eq("1"), remaining.capture());
        assertThat(Long.parseLong(remaining.getValue())).isBetween(20 * 60_000L - 5_000L, 20 * 60_000L);
    }

    @Test
    @DisplayName("해제 시각이 지났으면 Redis를 부르지 않는다 — 걸 것이 없다")
    @SuppressWarnings("unchecked")
    void skipsPastUntil() {
        // when
        adapter.extendUntil(new UserId(USER_ID), LocalDateTime.now().minusSeconds(1));

        // then
        verify(redisTemplate, never()).execute(any(RedisScript.class), anyList(), any(Object[].class));
    }

    @Test
    @DisplayName("스크립트는 남은 시간이 새 길이보다 짧을 때만 다시 건다 — 더 긴 쿨다운을 줄이지 않는다")
    void extendScriptKeepsLaterExpiry() throws IOException {
        // 스크립트는 Redis 없이 돌릴 수 없어 내용으로 계약을 고정한다 — 실제 동작은 E2E가 본다(키 없음 · 더 긴 키 · 더 짧은 키)
        String script = new ClassPathResource("scripts/extend_match_cooldown.lua")
                .getContentAsString(StandardCharsets.UTF_8);

        assertThat(script)
                .contains("redis.call('PTTL', KEYS[1])")
                .contains("remaining == -1 or remaining >= tonumber(ARGV[2])")
                .contains("redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])")
                .doesNotContain("TIME");
    }
}
