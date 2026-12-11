package com.runiverse.running_session.application.running.port.out;

import java.util.Map;

// 저장하며 매겨진 기록 번호와 조각 번호(조각 순번 → 번호)
public record CreatedRunningRecord(long runningRecordId, Map<Integer, Long> segmentIds) {

    public CreatedRunningRecord {
        segmentIds = Map.copyOf(segmentIds);
    }
}
