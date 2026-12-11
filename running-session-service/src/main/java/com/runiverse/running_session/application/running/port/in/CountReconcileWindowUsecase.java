package com.runiverse.running_session.application.running.port.in;

public interface CountReconcileWindowUsecase {

    // 대조 창에 든 기록 · 조각 · 구간 · 콤보 수를 세어 지표에 넣는다(I5, D-131)
    void count();
}
