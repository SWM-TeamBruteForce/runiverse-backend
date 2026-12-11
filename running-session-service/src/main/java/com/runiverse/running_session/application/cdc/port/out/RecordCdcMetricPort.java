package com.runiverse.running_session.application.cdc.port.out;

import java.time.Duration;

// CDC 지표 — 메트릭 이름 · 태그는 구현체가 정한다. 주기 작업이 돌 때마다 잰 값을 넣는다
public interface RecordCdcMetricPort {

    // 마지막 heartbeat 뒤 지난 시간 — 커넥터가 멈추면 늘어난다
    void heartbeatAge(Duration age);

    // heartbeat가 한 줄도 없다 — 커넥터가 한 번도 돌지 않았거나 표가 비었다. 알람이 울리게 둔다
    void heartbeatMissing();
}
