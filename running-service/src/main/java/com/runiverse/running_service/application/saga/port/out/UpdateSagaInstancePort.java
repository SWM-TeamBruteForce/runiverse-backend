package com.runiverse.running_service.application.saga.port.out;

import com.runiverse.running_service.domain.saga.SagaInstance;

// 잠근 saga의 상태 · 다시 보낼 시각 · 까닭을 고친다 — 부르는 트랜잭션과 함께 커밋된다
public interface UpdateSagaInstancePort {

    void update(SagaInstance sagaInstance);
}
