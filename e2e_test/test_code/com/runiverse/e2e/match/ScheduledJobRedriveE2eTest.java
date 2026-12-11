package com.runiverse.e2e.match;

import com.runiverse.e2e.E2eTestSupport;
import com.runiverse.e2e.LegacyEngineOnly;
import com.runiverse.e2e.SessionEngineOnly;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 밀린 예약 다시 돌리기(D-99 · D-128) — 타이머를 든 인스턴스가 죽거나 실행이 실패해 시각이 지나도 남은 예약을
// 주기 작업이 다시 실행한다. E2E는 기준을 5분 · 주기를 1초로 둔다(compose)
@DisplayName("배포 이미지 대상 밀린 예약 다시 돌리기 E2E 테스트")
class ScheduledJobRedriveE2eTest extends E2eTestSupport {

    private static final ZoneId APP_ZONE = ZoneId.of("Asia/Seoul");
    // 다른 매칭 E2E가 쓰지 않는 날짜 · 거리 — 같은 슬롯이면 남의 신청자가 방에 섞인다
    private static final LocalDate SLOT_DATE = LocalDate.now(APP_ZONE).plusDays(16);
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
    @SessionEngineOnly
    @DisplayName("세션 엔진이면 마감이 그 방의 러닝 예약 셋만 거둬, 시각이 지나도 메인이 시작 · 강제 종료하지 않는다(D-135)")
    void closeCancelsMainRunningJobsOnSession() {
        // given
        long room = openRoom(19);
        long neighbor = openRoom(21);

        // when
        missJob(room, "MATCH_CLOSE");
        awaitRoomStatus(room, "MATCHED");

        // then - 러닝 셋만 예약 시각 전에 실행됨으로 적힌다. 리마인더와 옆 방은 그대로다
        assertThat(queryMainDb("SELECT job_type || '|' || is_sent || '|' || coalesce((sent_at < execute_at)::text, '-') "
                + "FROM scheduled_jobs WHERE target_id = '" + room + "' AND job_type <> 'MATCH_CLOSE' ORDER BY job_type"))
                .containsExactly("RUNNING_FORCE_FINISH|true|true", "RUNNING_READY|true|true",
                        "RUNNING_REMINDER|false|-", "RUNNING_START|true|true");
        assertThat(queryMainDb("SELECT count(*) FROM scheduled_jobs WHERE target_id = '" + neighbor
                + "' AND is_sent = false")).containsExactly("5");

        // when - 러닝 셋의 시각이 지났다. 다시 돌리기는 이른 시각부터 집으므로 옆 방의 마감(9분 전)이 돌았으면
        // 이 방의 셋(10분 전)은 이미 지나간 뒤다 — 정해진 시간을 기다리지 않고 '돌지 않았음'을 본다
        executeMainDb("""
                BEGIN;
                UPDATE scheduled_jobs SET execute_at = (now() AT TIME ZONE 'Asia/Seoul') - interval '10 minutes'
                 WHERE target_id = '%d' AND job_type IN ('RUNNING_READY', 'RUNNING_START', 'RUNNING_FORCE_FINISH');
                UPDATE scheduled_jobs SET execute_at = (now() AT TIME ZONE 'Asia/Seoul') - interval '9 minutes'
                 WHERE target_id = '%d' AND job_type = 'MATCH_CLOSE';
                COMMIT;
                """.formatted(room, neighbor));
        awaitRoomStatus(neighbor, "MATCHED");

        // then
        awaitRoomStatus(room, "MATCHED");
    }

    @Test
    @LegacyEngineOnly
    @DisplayName("옛 엔진이면 만들 때 건 러닝 예약이 마감 뒤에도 그대로 돌아 시작 · 강제 종료한다 — 방 확정은 쓰지 않는다")
    void keepsMainRunningJobsOnLegacy() {
        // given
        long room = openRoom(19);

        // when
        missJob(room, "MATCH_CLOSE");
        awaitRoomStatus(room, "MATCHED");

        // then
        assertThat(queryMainDb("SELECT job_type FROM scheduled_jobs WHERE target_id = '" + room
                + "' AND is_sent = false ORDER BY job_type"))
                .containsExactly("RUNNING_FORCE_FINISH", "RUNNING_READY", "RUNNING_REMINDER", "RUNNING_START");
        assertThat(roomConfirmedCount(room)).containsExactly("0");
        missJob(room, "RUNNING_START");
        awaitRoomStatus(room, "STARTED");
        missJob(room, "RUNNING_FORCE_FINISH");
        awaitRoomStatus(room, "CANCELLED");
    }

    @Test
    @SessionEngineOnly
    @DisplayName("세션 엔진이어도 마감이 빠진 방은 메인 강제 종료가 정리한다 — 세션은 그 방을 모른다(D-135)")
    void forceFinishesRoomWhoseCloseWasMissed() {
        // given - 마감이 5번 실패해 멈춘 것처럼 다시는 돌지 않게 한다
        long room = openRoom(18);
        executeMainDb("UPDATE scheduled_jobs SET failed_attempts = 5 "
                + "WHERE job_type = 'MATCH_CLOSE' AND target_id = '" + room + "'");

        // when
        missJob(room, "RUNNING_FORCE_FINISH");

        // then
        awaitRoomStatus(room, "CANCELLED");
        assertThat(roomConfirmedCount(room)).containsExactly("0");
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

    private List<String> roomConfirmedCount(long room) {
        return queryMainDb("SELECT count(*) FROM outbox_events "
                + "WHERE topic = 'test.running-room.confirmed' AND aggregate_id = '" + room + "'");
    }
}
