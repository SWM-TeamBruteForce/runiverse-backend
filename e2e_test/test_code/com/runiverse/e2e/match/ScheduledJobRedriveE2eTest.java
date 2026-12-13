package com.runiverse.e2e.match;

import com.runiverse.e2e.E2eTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 밀린 예약 다시 돌리기(D-99 · D-128) — 타이머를 든 인스턴스가 죽거나 실행이 실패해 시각이 지나도 남은 예약을
// 주기 작업이 다시 실행한다. E2E는 기준을 5분 · 주기를 1초로 둔다(compose)
@DisplayName("배포 이미지 대상 밀린 예약 다시 돌리기 E2E 테스트")
class ScheduledJobRedriveE2eTest extends E2eTestSupport {

    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = RUN_DATE.plusDays(16);
    private static final int DISTANCE = 10000;

    @Test
    @DisplayName("타이머가 놓친 모집 마감 예약은 기준 시간이 지나면 주기 작업이 실행해 방을 확정한다")
    void redrivesMissedMatchClose() {
        // given - 매칭 방을 열었다. 마감 예약은 시작 10분 전이라 타이머는 한참 뒤에 깬다
        long room = openRoom(20);

        // when - 타이머를 든 인스턴스가 죽어 마감을 놓친 것처럼 예약 시각을 기준(5분)보다 앞으로 돌린다
        missJob(room, "MATCH_CLOSE");

        // then - 주기 작업이 실행 핸들러로 다시 불러 방이 확정되고 예약은 실행으로 적힌다. 실패는 없다
        awaitRoomStatus(room, "MATCHED");
        assertThat(queryMainDb("SELECT is_sent || '|' || failed_attempts FROM scheduled_jobs "
                + "WHERE job_type = 'MATCH_CLOSE' AND target_id = '" + room + "'")).containsExactly("true|0");
    }

    @Test
    @DisplayName("방을 만들면 모집 마감 · 리마인더 예약 둘만 건다 — 대기 · 시작 · 강제 종료는 방 확정을 받은 세션이 건다(D-140)")
    void schedulesOnlyMainJobs() {
        // when
        long room = openRoom(19);

        // then
        assertThat(queryMainDb("SELECT job_type FROM scheduled_jobs WHERE target_id = '" + room
                + "' ORDER BY job_type")).containsExactly("MATCH_CLOSE", "RUNNING_REMINDER");
    }

    private long openRoom(int hour) {
        return applyMatch(signUpAndOnboard(), SLOT_DATE.atTime(hour, 0), DISTANCE);
    }

    private void missJob(long room, String jobType) {
        executeMainDb("UPDATE scheduled_jobs SET execute_at = (now() AT TIME ZONE 'Asia/Seoul') - interval '10 minutes' "
                + "WHERE job_type = '" + jobType + "' AND target_id = '" + room + "'");
    }

    private void awaitRoomStatus(long room, String status) {
        assertThat(awaitMainDb("SELECT status FROM running_rooms WHERE running_room_id = " + room,
                rows -> rows.equals(List.of(status)))).containsExactly(status);
    }
}
