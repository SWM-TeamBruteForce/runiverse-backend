package com.runiverse.running_service.application.running.common;

import com.runiverse.running_service.application.common.port.out.UpdateUserAvgPacePort;
import com.runiverse.running_service.application.running.port.out.LoadRecentRunningPacesPort;
import com.runiverse.running_service.application.running.port.out.RecentRunningPace;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.user.vo.AvgPace;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

// 온보딩 평균 페이스를 최근 기록으로 다시 낸다 — 매칭이 이 값으로 방을 고른다.
// 기록을 만드는 쪽(끝내기)과 받은 기록을 반영하는 쪽이 같은 규칙을 쓰도록 한곳에 둔다.
// 트랜잭션은 부르는 쪽 것이다 — 기록을 넣은 트랜잭션 안에서 불러야 새 기록이 표본에 든다
@Component
@RequiredArgsConstructor
public class RunningAvgPaceRecalculator {

    // 이만큼 쌓여야 실측 평균으로 갈아탄다. 그전에는 온보딩 입력값을 쓴다.
    // 늘리면 자기 신고값이 오래 남고, 줄이면 한 번의 회복 러닝에 매칭 페이스가 흔들린다
    private static final int SAMPLE_SIZE = 5;

    private final LoadRecentRunningPacesPort loadRecentRunningPacesPort;
    private final UpdateUserAvgPacePort updateUserAvgPacePort;

    // 최근 N건의 거리 합·시간 합으로 다시 낸다. 기록별 avg_pace의 산술 평균은
    // 300m 러닝과 10km 러닝을 같은 무게로 세서 짧은 기록이 값을 끌고 간다.
    // 온보딩 행이 없으면 저장에서 예외가 난다 — 건너뛸지는 부르는 쪽이 정한다
    public void recalculate(UserId userId) {
        List<RecentRunningPace> recent = loadRecentRunningPacesPort.loadRecent(userId, SAMPLE_SIZE);
        // 표본이 덜 찼으면 온보딩 입력값을 그대로 둔다 — 한두 번의 실측으로 갈아치우면
        // 컨디션 나쁜 하루가 그대로 실력이 된다. 자기 신고값이라도 '평소'에는 더 가깝다
        if (recent.size() < SAMPLE_SIZE) {
            return;
        }
        long meters = 0;
        long seconds = 0;
        for (RecentRunningPace record : recent) {
            meters += record.totalDistanceMeters();
            seconds += record.totalDurationSeconds();
        }
        // total_distance는 1 이상이 보장돼(ck_running_record_total_distance) 0으로 나눌 일이 없다
        updateUserAvgPacePort.updateAvgPace(userId, AvgPace.clamped((int) (seconds * 1000 / meters)));
    }
}
