package com.runiverse.running_session.unit_test.running.domain.player;

import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

public class RunningPlayerEndReasonTest {

    @Test
    @DisplayName("끝난 이유는 러닝 DB CHECK와 같은 일곱 값이다")
    void endReasonsMatchRunningDbCheck() {
        // when & then -> 값을 더하면 ck_running_player_end_reason과 손 SQL도 같이 넓혀야 한다
        assertThat(Arrays.stream(RunningPlayerEndReason.values()).map(Enum::name))
                .containsExactly("COMPLETED", "GOAL_REACHED", "EARLY_FINISH", "FORCE_FINISHED",
                        "NO_SHOW", "LEFT_AFTER_CONFIRM", "ACCOUNT_DELETION");
    }
}
