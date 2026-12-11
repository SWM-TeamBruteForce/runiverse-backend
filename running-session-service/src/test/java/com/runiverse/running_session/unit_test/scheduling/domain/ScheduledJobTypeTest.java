package com.runiverse.running_session.unit_test.scheduling.domain;

import com.runiverse.running_session.domain.scheduling.vo.ScheduledJobType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

public class ScheduledJobTypeTest {

    @Test
    @DisplayName("세션 예약은 확정 뒤 세 종류뿐이다")
    void onlyPostConfirmJobs() {
        // when & then -> 모집 마감 · 시작 전 푸시는 메인에 남는다(D-99)
        assertThat(Arrays.stream(ScheduledJobType.values()).map(Enum::name))
                .containsExactly("RUNNING_READY", "RUNNING_START", "RUNNING_FORCE_FINISH");
    }
}
