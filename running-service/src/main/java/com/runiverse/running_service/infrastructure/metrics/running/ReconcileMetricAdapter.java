package com.runiverse.running_service.infrastructure.metrics.running;

import com.runiverse.running_service.application.running.command.reconcile.ReconcileCounts;
import com.runiverse.running_service.application.running.port.out.RecordReconcileMetricPort;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicLong;

// 대조 창의 수(D-131) — 메인과 세션이 같은 이름 · 태그로 내고 공통 태그 application으로 갈린다.
// 주기 작업이 마지막으로 센 값이다. 인스턴스마다 같은 표를 세므로 알람은 max로 본다
@Component
public class ReconcileMetricAdapter implements RecordReconcileMetricPort {

    private static final String COUNT = "runiverse.running.reconcile.count";

    private final AtomicLong records = new AtomicLong();
    private final AtomicLong segments = new AtomicLong();
    private final AtomicLong splits = new AtomicLong();
    private final AtomicLong combos = new AtomicLong();

    public ReconcileMetricAdapter(MeterRegistry meterRegistry) {
        register(meterRegistry, "records", records);
        register(meterRegistry, "segments", segments);
        register(meterRegistry, "splits", splits);
        register(meterRegistry, "combos", combos);
    }

    @Override
    public void windowCounts(ReconcileCounts counts) {
        records.set(counts.records());
        segments.set(counts.segments());
        splits.set(counts.splits());
        combos.set(counts.combos());
    }

    private static void register(MeterRegistry meterRegistry, String kind, AtomicLong value) {
        Gauge.builder(COUNT, value, AtomicLong::get)
                .tag("kind", kind)
                .description("대조 창에 든 수 — 메인 사본과 러닝 DB를 견준다")
                .register(meterRegistry);
    }
}
