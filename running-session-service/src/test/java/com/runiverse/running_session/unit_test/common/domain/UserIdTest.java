package com.runiverse.running_session.unit_test.common.domain;

import com.runiverse.running_session.domain.common.exception.InvalidUserIdFormatException;
import com.runiverse.running_session.domain.common.exception.UserIdRequiredException;
import com.runiverse.running_session.domain.common.vo.UserId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class UserIdTest {

    @Test
    @DisplayName("UUIDv7이면 만들어진다")
    void uuidV7Success() {
        // given
        UUID value = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");

        // when & then
        assertThat(new UserId(value).value()).isEqualTo(value);
    }

    @Test
    @DisplayName("없거나 v7이 아니면 예외가 발생한다")
    void invalidUserIdFails() {
        // when & then
        assertThatThrownBy(() -> new UserId(null)).isInstanceOf(UserIdRequiredException.class);
        assertThatThrownBy(() -> new UserId(UUID.randomUUID())).isInstanceOf(InvalidUserIdFormatException.class);
    }
}
