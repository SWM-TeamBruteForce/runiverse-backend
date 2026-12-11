package com.runiverse.running_session.application.running.command.reconcile;

// 대조 창 하나의 수 — 메인 · 세션이 같은 창을 따로 세고 지표에서 견준다(D-131)
public record ReconcileCounts(long records, long segments, long splits, long combos) {
}
