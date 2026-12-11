package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.application.running.command.reconcile.ReconcileCounts;

// 대조 지표 — 메트릭 이름 · 태그는 구현체가 정한다. 주기 작업이 돌 때마다 센 값을 넣는다
public interface RecordReconcileMetricPort {

    void windowCounts(ReconcileCounts counts);
}
