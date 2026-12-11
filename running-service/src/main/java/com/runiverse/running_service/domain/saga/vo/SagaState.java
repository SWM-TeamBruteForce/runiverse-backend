package com.runiverse.running_service.domain.saga.vo;

public enum SagaState {
    PENDING,   // 정리 대기 — 다시 보낼 시각이 지나면 같은 saga ID로 요청을 다시 쓴다
    COMPLETED; // 끝 — 더 보내지 않는다

    public boolean isPending() {
        return this == PENDING;
    }
}
