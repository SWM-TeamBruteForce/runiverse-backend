package com.runiverse.running_service.infrastructure.metrics.user;

import com.runiverse.running_service.application.user.port.out.RecordAccountDeletionMetricPort;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
public class AccountDeletionMetricAdapter implements RecordAccountDeletionMetricPort {

    private static final String STALLED = "runiverse.user.deletion.stalled";

    // 다시 보내기가 마지막으로 센 값 — 지표를 긁을 때 DB를 읽지 않는다. 인스턴스마다 같은 표를 세므로 알람은 max로 본다
    private final AtomicLong stalled = new AtomicLong();

    public AccountDeletionMetricAdapter(MeterRegistry meterRegistry) {
        Gauge.builder(STALLED, stalled, AtomicLong::get)
                .description("접수 뒤 기준 시간이 지나도 끝나지 않은 탈퇴 수")
                .register(meterRegistry);
    }

    @Override
    public void stalled(long count) {
        stalled.set(count);
    }
}
