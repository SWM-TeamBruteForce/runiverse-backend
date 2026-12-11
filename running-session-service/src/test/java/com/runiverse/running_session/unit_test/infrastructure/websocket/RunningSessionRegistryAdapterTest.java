package com.runiverse.running_session.unit_test.infrastructure.websocket;

import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.infrastructure.websocket.RunningSessionRegistryAdapter;
import com.runiverse.running_session.support.FakeRunningConnection;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("러닝 연결표 어댑터 단위 테스트")
class RunningSessionRegistryAdapterTest {

    private static final UserId USER = new UserId(UUID.fromString("01a1e874-91e8-73b4-9680-d7f377cbd009"));
    private static final Instant T0 = Instant.parse("2026-12-08T10:00:00Z");

    private final RunningSessionRegistryAdapter adapter = new RunningSessionRegistryAdapter();

    @Test
    @DisplayName("처음 등록하면 밀려난 연결이 없고 찾으면 그 연결이 나온다")
    void registersFirstConnection() {
        FakeRunningConnection first = new FakeRunningConnection("s1", T0);

        assertThat(adapter.register(USER, first)).isEmpty();
        assertThat(adapter.find(USER)).containsSame(first);
    }

    @Test
    @DisplayName("다른 연결로 다시 등록하면 이전 연결을 돌려주고 새 연결이 자리를 갖는다")
    void returnsSupersededConnection() {
        FakeRunningConnection first = new FakeRunningConnection("s1", T0);
        FakeRunningConnection second = new FakeRunningConnection("s2", T0.plusSeconds(5));
        adapter.register(USER, first);

        assertThat(adapter.register(USER, second)).containsSame(first);
        assertThat(adapter.find(USER)).containsSame(second);
    }

    @Test
    @DisplayName("같은 연결의 재등록(RUNNING_START 재전송)은 밀어낼 것이 없다")
    void sameConnectionIsNotSuperseded() {
        FakeRunningConnection first = new FakeRunningConnection("s1", T0);
        adapter.register(USER, first);

        assertThat(adapter.register(USER, first)).isEmpty();
    }

    @Test
    @DisplayName("새 연결이 자리를 가져간 뒤 옛 연결을 빼면 아무것도 빠지지 않는다")
    void removeIgnoresSupersededConnection() {
        FakeRunningConnection first = new FakeRunningConnection("s1", T0);
        FakeRunningConnection second = new FakeRunningConnection("s2", T0.plusSeconds(5));
        adapter.register(USER, first);
        adapter.register(USER, second);

        assertThat(adapter.remove(USER, first)).isFalse();
        assertThat(adapter.find(USER)).containsSame(second);
    }

    @Test
    @DisplayName("자기 연결을 빼면 표에서 사라진다")
    void removesOwnConnection() {
        FakeRunningConnection first = new FakeRunningConnection("s1", T0);
        adapter.register(USER, first);

        assertThat(adapter.remove(USER, first)).isTrue();
        assertThat(adapter.find(USER)).isEmpty();
    }
}
