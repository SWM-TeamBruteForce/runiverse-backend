package com.runiverse.running_service.application.saga.port.out;

import java.util.UUID;

public interface GenerateSagaIdPort {

    // saga 하나의 ID — DB가 매기지 않는다. 정리 요청 본문(14-5 saga_id)에 실려 완료(14-6)와 짝을 맞춘다
    UUID generate();
}
