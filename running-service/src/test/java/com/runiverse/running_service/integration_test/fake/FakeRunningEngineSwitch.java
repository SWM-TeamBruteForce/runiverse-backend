package com.runiverse.running_service.integration_test.fake;

import com.runiverse.running_service.application.running.port.out.LoadRunningEnginePort;
import com.runiverse.running_service.domain.running.engine.vo.RunningEngine;

// running_engine_switch 행을 대신한다 — 운영처럼 행이 없는 LEGACY로 시작하고, 테스트가 SESSION으로 바꾼다
public class FakeRunningEngineSwitch implements LoadRunningEnginePort {

    private RunningEngine engine = RunningEngine.LEGACY;

    @Override
    public RunningEngine load() {
        return engine;
    }

    public void switchTo(RunningEngine engine) {
        this.engine = engine;
    }
}
