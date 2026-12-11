package com.runiverse.running_service.application.scheduling.port.out;

public interface CountStuckJobsPort {

    // 실행되지 않았는데 실패가 maxFailures 이상이라 다시 돌리지 않는 예약 수
    long countStuck(int maxFailures);
}
