package com.runiverse.running_service.application.running.port.out;

// 메인이 사본으로 반영하는 러닝 결과 이벤트 종류(api-spec 14-3 · 14-4)
public enum ReplicaEvent {
    PARTICIPANT_RESULT,
    ROOM_COMBOS
}
