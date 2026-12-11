package com.runiverse.running_service.application.running.port.out;

import com.runiverse.running_service.domain.running.engine.vo.RunningEngine;

// 지금 엔진 스위치 값(D-102) — 설정 행이 없으면 LEGACY다(넣는 걸 빠뜨려도 방 확정이 새지 않는 쪽)
public interface LoadRunningEnginePort {

    RunningEngine load();
}
