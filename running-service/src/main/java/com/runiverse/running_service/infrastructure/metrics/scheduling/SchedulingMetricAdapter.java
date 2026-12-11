package com.runiverse.running_service.infrastructure.metrics.scheduling;

import com.runiverse.running_service.application.scheduling.port.out.RecordSchedulingMetricPort;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

@Component
public class SchedulingMetricAdapter implements RecordSchedulingMetricPort {

    private static final String STUCK = "runiverse.scheduling.jobs.stuck";
    private static final String OVERDUE_MATCHING = "runiverse.match.close.overdue";

    // 밀린 예약 다시 돌리기가 마지막으로 센 값 — 긁을 때 DB를 읽지 않는다. 인스턴스마다 같은 표를 세므로 알람은 max로 본다
    private final AtomicLong stuck = new AtomicLong();
    private final AtomicLong overdueMatching = new AtomicLong();

    public SchedulingMetricAdapter(MeterRegistry meterRegistry) {
        Gauge.builder(STUCK, stuck, AtomicLong::get)
                .description("다시 실행해도 계속 실패해 멈춘 예약 수")
                .register(meterRegistry);
        Gauge.builder(OVERDUE_MATCHING, overdueMatching, AtomicLong::get)
                .description("마감 시각이 지나고도 모집 중인 방 수")
                .register(meterRegistry);
    }

    @Override
    public void stuckJobs(long count) {
        stuck.set(count);
    }

    @Override
    public void overdueMatchingRooms(long count) {
        overdueMatching.set(count);
    }
}
