package com.runiverse.running_service.application.user.port.in;

public interface ResendAccountCleanupUsecase {

    // 다시 보낼 시각이 지난 탈퇴 saga마다 정리 요청(14-5)을 같은 saga ID로 다시 쓴다
    void resendDue();
}
