package com.runiverse.running_session.unit_test.running.domain.room;

import com.runiverse.running_session.domain.running.room.exception.RunningRoomTypeRequiredException;
import com.runiverse.running_session.domain.running.room.exception.UnsupportedRunningRoomTypeException;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class RunningRoomTypeTest {

    @ParameterizedTest
    @EnumSource(RunningRoomType.class)
    @DisplayName("모든 종류는 자기 이름으로 변환된다")
    void fromExactNameSuccess(RunningRoomType type) {
        // when & then -> 값이 추가돼도 변환이 빠지지 않게 한다
        assertThat(RunningRoomType.from(type.name())).isEqualTo(type);
    }

    @ParameterizedTest
    @ValueSource(strings = {"solo", "Solo", "sOlO"})
    @DisplayName("대소문자를 가리지 않는다")
    void fromIsCaseInsensitive(String value) {
        // when & then
        assertThat(RunningRoomType.from(value)).isEqualTo(RunningRoomType.SOLO);
    }

    @ParameterizedTest
    @ValueSource(strings = {"  MATCH", "MATCH  ", "\tMATCH\n"})
    @DisplayName("앞뒤 공백은 제거된다")
    void fromTrimsWhitespace(String value) {
        // when & then
        assertThat(RunningRoomType.from(value)).isEqualTo(RunningRoomType.MATCH);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    @DisplayName("null이거나 공백뿐이면 예외가 발생한다")
    void fromBlankValueFails(String value) {
        // when & then
        assertThatThrownBy(() -> RunningRoomType.from(value))
                .isInstanceOf(RunningRoomTypeRequiredException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RANDOM", "MATCHING", "SOLO_RUN", "1"})
    @DisplayName("정의되지 않은 값이면 예외가 발생한다")
    void fromUnknownValueFails(String value) {
        // when & then -> 받은 이벤트의 오타가 조용히 다른 종류로 저장되지 않게 한다
        assertThatThrownBy(() -> RunningRoomType.from(value))
                .isInstanceOf(UnsupportedRunningRoomTypeException.class);
    }
}
