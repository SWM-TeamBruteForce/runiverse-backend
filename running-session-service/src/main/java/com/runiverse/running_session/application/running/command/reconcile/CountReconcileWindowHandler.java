package com.runiverse.running_session.application.running.command.reconcile;

import com.runiverse.running_session.application.running.port.in.CountReconcileWindowUsecase;
import com.runiverse.running_session.application.running.port.out.CountReconcileWindowPort;
import com.runiverse.running_session.application.running.port.out.RecordReconcileMetricPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;

// 러닝 DB ↔ 메인 사본 대조(I5, D-131) — 두 DB는 주인이 달라 한 앱이 둘을 함께 읽지 않는다.
// 메인 · 세션이 같은 창의 수를 각자 세어 지표로 내고, 알람이 세션 − 메인 차이를 본다. 긁을 때 DB를 읽지 않는다
@Service
@RequiredArgsConstructor
public class CountReconcileWindowHandler implements CountReconcileWindowUsecase {

    private final CountReconcileWindowPort countReconcileWindowPort;
    private final RecordReconcileMetricPort recordReconcileMetricPort;
    private final ReconcileProperties properties;

    @Override
    public void count() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime from = now.minus(properties.window());
        LocalDateTime to = now.minus(properties.grace());
        recordReconcileMetricPort.windowCounts(countReconcileWindowPort.count(from, to));
    }
}
