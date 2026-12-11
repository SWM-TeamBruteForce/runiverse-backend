package com.runiverse.running_service.application.scheduling.port.in;

public interface RedriveOverdueJobsUsecase {

    // 시각이 지났는데 아직 실행되지 않은 예약을 다시 실행한다 — 타이머를 든 인스턴스가 죽었거나 실행이 실패한 예약이다
    void redrive();
}
