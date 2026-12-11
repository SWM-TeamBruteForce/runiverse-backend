package com.runiverse.running_service.application.running.port.out;

import com.runiverse.running_service.application.running.command.reconcile.ReconcileCounts;

import java.time.LocalDateTime;

public interface CountReconcileWindowPort {

    // 끝난 시각(기록 end_at, 콤보 end_at)이 [from, to)에 드는 것 — 구간 · 조각은 그 기록에 딸린 것을 센다
    ReconcileCounts count(LocalDateTime from, LocalDateTime to);
}
