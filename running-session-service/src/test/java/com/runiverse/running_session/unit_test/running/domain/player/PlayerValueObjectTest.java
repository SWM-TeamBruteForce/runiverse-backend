package com.runiverse.running_session.unit_test.running.domain.player;

import com.runiverse.running_session.domain.running.player.exception.InvalidPlayerProfileException;
import com.runiverse.running_session.domain.running.player.exception.InvalidPlayerWeightException;
import com.runiverse.running_session.domain.running.player.vo.PlayerProfile;
import com.runiverse.running_session.domain.running.player.vo.Weight;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class PlayerValueObjectTest {

    @Test
    @DisplayName("몸무게는 소수 한 자리로 맞춘다")
    void weightIsScaledToOneDecimal() {
        // when & then
        assertThat(new Weight(new BigDecimal("68.46")).kg()).isEqualByComparingTo("68.5");
    }

    @Test
    @DisplayName("몸무게는 메인 범위 밖이어도 칼럼에 들어가면 받는다")
    void weightOutsideMainRangeIsAccepted() {
        // when & then -> 메인 규칙이 바뀌어 방 확정이 막히면 그 방이 세션에 없다
        assertThat(new Weight(new BigDecimal("15.0")).kg()).isEqualByComparingTo("15.0");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1.0", "1000.0"})
    @DisplayName("몸무게가 0 이하이거나 칼럼을 넘으면 예외가 발생한다")
    void invalidWeightFails(String kg) {
        // when & then
        assertThatThrownBy(() -> new Weight(new BigDecimal(kg)))
                .isInstanceOf(InvalidPlayerWeightException.class);
    }

    @Test
    @DisplayName("몸무게가 없으면 예외가 발생한다")
    void nullWeightFails() {
        // when & then
        assertThatThrownBy(() -> new Weight(null)).isInstanceOf(InvalidPlayerWeightException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "닉네임이열여섯자를넘어가면안됩니다아"})
    @DisplayName("닉네임이 없거나 칼럼을 넘으면 예외가 발생한다")
    void invalidNicknameFails(String nickname) {
        // when & then
        assertThatThrownBy(() -> new PlayerProfile(nickname, null))
                .isInstanceOf(InvalidPlayerProfileException.class);
    }

    @Test
    @DisplayName("사진 key는 없어도 되지만 빈 문자열이나 255자를 넘으면 예외가 발생한다")
    void invalidImageKeyFails() {
        // when & then
        assertThat(new PlayerProfile("완두콩", null).getProfileImageKey()).isEmpty();
        assertThatThrownBy(() -> new PlayerProfile("완두콩", " "))
                .isInstanceOf(InvalidPlayerProfileException.class);
        assertThatThrownBy(() -> new PlayerProfile("완두콩", "k".repeat(256)))
                .isInstanceOf(InvalidPlayerProfileException.class);
    }
}
