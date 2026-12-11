package com.runiverse.running_service.application.saga.port.out;

import com.runiverse.running_service.domain.saga.SagaInstance;

// 새 saga를 남긴다 — 부르는 트랜잭션과 함께 커밋된다. 같은 대상의 끝나지 않은 saga는 하나뿐이다(부분 유니크 인덱스)
public interface SaveSagaInstancePort {

    void save(SagaInstance sagaInstance);
}
