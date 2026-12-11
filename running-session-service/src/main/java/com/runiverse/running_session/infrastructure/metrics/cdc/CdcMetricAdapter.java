package com.runiverse.running_session.infrastructure.metrics.cdc;

import com.runiverse.running_session.application.cdc.port.out.RecordCdcMetricPort;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

// 메인과 같은 이름으로 내고 공통 태그 application으로 갈린다(D-134) — 메인 값은 메인 커넥터, 세션 값은 러닝 DB 커넥터다
@Component
public class CdcMetricAdapter implements RecordCdcMetricPort {

    private static final String HEARTBEAT_AGE = "runiverse.cdc.heartbeat.age";

    // 주기 작업이 마지막으로 잰 값(초) — 긁을 때 DB를 읽지 않는다. 아직 재지 않았으면 NaN이라 알람이 판단하지 않는다.
    // heartbeat가 한 줄도 없으면 +Inf로 두어 '≥ 3분' 알람이 울리게 한다
    private final AtomicReference<Double> ageSeconds = new AtomicReference<>(Double.NaN);

    public CdcMetricAdapter(MeterRegistry meterRegistry) {
        Gauge.builder(HEARTBEAT_AGE, ageSeconds, AtomicReference::get)
                .description("러닝 DB 커넥터가 마지막으로 heartbeat를 쓴 뒤 지난 시간")
                .baseUnit("seconds")
                .register(meterRegistry);
    }

    @Override
    public void heartbeatAge(Duration age) {
        ageSeconds.set(age.toMillis() / 1000.0);
    }

    @Override
    public void heartbeatMissing() {
        ageSeconds.set(Double.POSITIVE_INFINITY);
    }
}
