package com.runiverse.running_session.unit_test.infrastructure.redis;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.infrastructure.redis.running.RunningAccountCloseRedisAdapter;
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
import tools.jackson.databind.json.JsonMapper;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("탈퇴 연결 닫기 발행 어댑터 단위 테스트")
class RunningAccountCloseRedisAdapterTest {

    private static final Long ROOM_ID = 125L;
    private static final UUID USER = UUID.fromString("01a0f2d4-6180-7000-8000-446655440000");

    @Mock
    private StringRedisTemplate redisTemplate;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private RunningAccountCloseRedisAdapter adapter;
    private LogCapture log;

    @BeforeEach
    void setUp() {
        adapter = new RunningAccountCloseRedisAdapter(redisTemplate, jsonMapper);
        log = LogCapture.of(RunningAccountCloseRedisAdapter.class);
    }

    @AfterEach
    void tearDown() {
        log.stop();
    }

    @Test
    @DisplayName("그 방 채널에 ACCOUNT_CLOSE 봉투로 사용자 번호를 낸다")
    void publishesToRoomChannel() {
        // when
        adapter.publish(ROOM_ID, USER);

        // then
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(redisTemplate).convertAndSend(eq("running-session:room:" + ROOM_ID), body.capture());
        assertThat(jsonMapper.readTree(body.getValue()).toString()).isEqualTo(
                "{\"type\":\"ACCOUNT_CLOSE\",\"data\":{\"userId\":\"" + USER + "\"}}");
    }

    @Test
    @DisplayName("Redis가 닿지 않으면 던지지 않고 ERROR로 남긴다 — 정리는 이미 커밋됐다")
    void logsRedisFailure() {
        // given
        willThrow(new RedisConnectionFailureException("redis down"))
                .given(redisTemplate).convertAndSend(anyString(), any());

        // when & then
        assertThatCode(() -> adapter.publish(ROOM_ID, USER)).doesNotThrowAnyException();
        assertThat(log.messages(Level.ERROR)).containsExactly(
                "[러닝] 탈퇴 사용자 연결 닫기 발행 실패: Redis 오류 - roomId=" + ROOM_ID + ", userId=" + USER);
    }
}
