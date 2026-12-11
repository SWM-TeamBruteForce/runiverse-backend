package com.runiverse.running_service.application.saga.port.out;

import com.runiverse.running_service.domain.saga.SagaInstance;

import java.util.Optional;
import java.util.UUID;

// saga 한 줄을 잠그고 읽는다 — 정리 완료 받기와 다시 보내기(주기 작업)가 같은 줄을 함께 바꾸지 않게 한다
public interface LockSagaInstancePort {

    Optional<SagaInstance> lockById(UUID sagaId);
}
