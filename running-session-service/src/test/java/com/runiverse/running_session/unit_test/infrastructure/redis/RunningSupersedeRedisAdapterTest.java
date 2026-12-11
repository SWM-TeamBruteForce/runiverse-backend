package com.runiverse.running_session.unit_test.infrastructure.redis;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.infrastructure.redis.running.RunningSupersedeRedisAdapter;
import com.runiverse.running_session.support.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("이전 세션 종료 통지 발행 어댑터 단위 테스트")
class RunningSupersedeRedisAdapterTest {

    private static final Long ROOM_ID = 42L;
    private static final UUID USER_ID = UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009");
    private static final Instant REGISTERED_AT = Instant.parse("2026-12-08T10:00:00.123Z");

    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    @Mock
    private StringRedisTemplate redisTemplate;

    private RunningSupersedeRedisAdapter adapter;
    private LogCapture log;

    @BeforeEach
    void setUp() {
        adapter = new RunningSupersedeRedisAdapter(redisTemplate, jsonMapper);
        log = LogCapture.of(RunningSupersedeRedisAdapter.class);
    }

    @AfterEach
    void tearDown() {
        log.stop();
    }

    @Test
    @DisplayName("세션 접두어 방 채널에 이긴 연결 id와 등록 시각을 실어 발행한다")
    void publishesToSessionRoomChannel() {
        // when
        adapter.publish(USER_ID, ROOM_ID, "session-1", REGISTERED_AT);

        // then -> 옛 엔진 채널(running:room:*)과 갈린다(D-118 1)
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(redisTemplate).convertAndSend(eq("running-session:room:" + ROOM_ID), body.capture());
        JsonNode sent = jsonMapper.readTree(body.getValue());
        assertThat(sent.get("type").asString()).isEqualTo("SUPERSEDE");
        assertThat(sent.get("data").get("winnerSessionId").asString()).isEqualTo("session-1");
        assertThat(sent.get("data").has("winnerRegisteredAt")).isTrue();
    }

    @Test
    @DisplayName("발행 중 Redis가 닿지 않으면 원인 예외를 담아 ERROR로 남기고 업무 예외로 갈아끼운다")
    void logsRedisFailureOnPublish() {
        // given
        willThrow(new RedisConnectionFailureException("redis down"))
                .given(redisTemplate).convertAndSend(anyString(), any());

        // when
        assertThatThrownBy(() -> adapter.publish(USER_ID, ROOM_ID, "session-1", REGISTERED_AT))
                .isInstanceOf(RunningSessionUnavailableException.class);

        // then -> 업무 예외로 갈아끼우면 원래 원인은 여기서만 보인다
        assertThat(log.messages(Level.ERROR))
                .containsExactly("[러닝] 이전 세션 종료 통지 발행 실패: Redis 오류 - roomId=" + ROOM_ID + ", userId=" + USER_ID);
        assertThat(log.events(Level.ERROR).getFirst().getThrowableProxy()).isNotNull();
    }
}
