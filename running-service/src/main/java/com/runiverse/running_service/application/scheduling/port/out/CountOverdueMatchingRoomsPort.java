package com.runiverse.running_service.application.scheduling.port.out;

import java.time.LocalDateTime;

public interface CountOverdueMatchingRoomsPort {

    // 아직 모집 중(MATCHING)인데 시작 시각이 기준 전인 방 수 — 매칭 · 초대는 마감 오프셋이 달라 기준을 따로 받는다
    long countOverdue(LocalDateTime matchStartBefore, LocalDateTime inviteStartBefore);
}
