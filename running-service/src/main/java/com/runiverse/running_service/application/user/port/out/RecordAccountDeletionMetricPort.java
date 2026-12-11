package com.runiverse.running_service.application.user.port.out;

// 탈퇴 saga 지표 — 메트릭 이름 · 태그는 구현체가 정한다
public interface RecordAccountDeletionMetricPort {

    // 다시 보내기가 돌 때마다 — 접수 뒤 기준 시간이 지나도 처리 중인 탈퇴 수. 0이 아니면 알람이다
    void stalled(long count);
}
