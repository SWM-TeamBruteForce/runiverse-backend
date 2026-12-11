package com.runiverse.running_service.application.scheduling.port.out;

// 예약 지표 — 메트릭 이름 · 태그는 구현체가 정한다. 밀린 예약 다시 돌리기가 돌 때마다 센 값을 넣는다
public interface RecordSchedulingMetricPort {

    // 다시 돌려도 계속 실패해 멈춘 예약 수 — 0이 아니면 알람이다
    void stuckJobs(long count);

    // 마감 시각이 지나고도 모집 중인 방 수 — 마감 예약이 빠졌거나 멈췄다(D-71). 0이 아니면 알람이다
    void overdueMatchingRooms(long count);
}
