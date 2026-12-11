package com.runiverse.running_service.application.cdc.port.in;

public interface RecordCdcHeartbeatAgeUsecase {

    // 메인 커넥터가 마지막으로 heartbeat를 쓴 뒤 지난 시간을 지표에 넣는다(D-101 · D-129)
    void record();
}
