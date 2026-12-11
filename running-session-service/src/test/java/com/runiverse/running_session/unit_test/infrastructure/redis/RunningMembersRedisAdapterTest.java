package com.runiverse.running_session.unit_test.infrastructure.redis;

import ch.qos.logback.classic.Level;
import com.runiverse.running_session.infrastructure.redis.running.RunningMembersRedisAdapter;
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


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
@DisplayName("대기 멤버 변화 발행 어댑터 단위 테스트")
class RunningMembersRedisAdapterTest {

    private static final Long ROOM_ID = 125L;

    @Mock
    private StringRedisTemplate redisTemplate;

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private RunningMembersRedisAdapter adapter;
    private LogCapture log;

    @BeforeEach
    void setUp() {
        adapter = new RunningMembersRedisAdapter(redisTemplate, jsonMapper);
        log = LogCapture.of(RunningMembersRedisAdapter.class);
    }

    @AfterEach
    void tearDown() {
        log.stop();
    }

    @Test
    @DisplayName("그 방 채널에 MEMBERS 봉투로 방 번호만 낸다 — 목록은 받는 인스턴스가 만든다")
    void publishesToRoomChannel() {
        // when
        adapter.publish(ROOM_ID);

        // then
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(redisTemplate).convertAndSend(eq("running-session:room:" + ROOM_ID), body.capture());
        assertThat(jsonMapper.readTree(body.getValue()).toString()).isEqualTo(
                "{\"type\":\"MEMBERS\",\"data\":{\"runningRoomId\":125}}");
    }

    @Test
    @DisplayName("Redis가 닿지 않으면 던지지 않고 ERROR로 남긴다 — 이탈은 이미 커밋됐다")
    void logsRedisFailure() {
        // given
        willThrow(new RedisConnectionFailureException("redis down"))
                .given(redisTemplate).convertAndSend(anyString(), any());

        // when & then
        assertThatCode(() -> adapter.publish(ROOM_ID)).doesNotThrowAnyException();
        assertThat(log.messages(Level.ERROR))
                .containsExactly("[러닝] 대기 멤버 변화 발행 실패: Redis 오류 - roomId=" + ROOM_ID);
    }
}
