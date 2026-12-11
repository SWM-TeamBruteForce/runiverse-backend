package com.runiverse.running_service.domain.saga.vo;

// 메인이 지휘하는 saga 종류 — 지금은 탈퇴 하나다(D-43). 다른 saga가 생기면 같은 진행표를 쓴다(D-89)
public enum SagaType {
    ACCOUNT_DELETION // 대상은 사용자 ID
}
