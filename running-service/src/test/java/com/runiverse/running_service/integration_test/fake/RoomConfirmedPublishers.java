package com.runiverse.running_service.integration_test.fake;

import com.runiverse.running_service.application.common.port.out.LoadPlayerProfilesPort;
import com.runiverse.running_service.application.match.common.InviteProperties;
import com.runiverse.running_service.application.match.common.MatchProperties;
import com.runiverse.running_service.application.running.common.RoomConfirmedPublisher;
import com.runiverse.running_service.application.running.common.RunningFinishProperties;
import com.runiverse.running_service.application.running.port.out.LoadUserWeightPort;
import com.runiverse.running_service.application.running.port.out.PublishRoomConfirmedPort;

import java.time.Duration;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

// 방 확정 조립기를 테스트에서 만든다 — 확정을 보지 않는 테스트는 discarding()으로 보낸 이벤트를 버린다
public final class RoomConfirmedPublishers {

    // application.properties와 같은 값 — 본문에 실리는 오프셋 · 쿨다운을 테스트가 확인한다
    public static final MatchProperties MATCH_PROPERTIES = new MatchProperties(
            Duration.ofMinutes(10), Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofHours(6),
            10, Duration.ofMinutes(20),
            LocalTime.of(18, 0), LocalTime.of(22, 0), Duration.ofMinutes(60), List.of(3_000, 5_000, 10_000));
    public static final InviteProperties INVITE_PROPERTIES = new InviteProperties(
            Duration.ofMinutes(10), Duration.ofMinutes(1), 1_000, 42_195, 5);
    public static final RunningFinishProperties RUNNING_FINISH_PROPERTIES = new RunningFinishProperties(
            10, Duration.ofMinutes(20));

    private RoomConfirmedPublishers() {
    }

    public static RoomConfirmedPublisher discarding() {
        return of(userId -> Optional.empty(), ids -> Map.of(), new InMemoryRoomConfirmedEvents());
    }

    public static RoomConfirmedPublisher of(LoadUserWeightPort weights,
                                            LoadPlayerProfilesPort profiles, PublishRoomConfirmedPort events) {
        return new RoomConfirmedPublisher(weights, profiles, events,
                MATCH_PROPERTIES, INVITE_PROPERTIES, RUNNING_FINISH_PROPERTIES);
    }
}
