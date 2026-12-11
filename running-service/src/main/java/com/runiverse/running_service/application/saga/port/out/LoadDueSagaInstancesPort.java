package com.runiverse.running_service.application.saga.port.out;

import com.runiverse.running_service.domain.saga.SagaInstance;

import java.time.LocalDateTime;
import java.util.List;

public interface LoadDueSagaInstancesPort {

    // 다시 보낼 시각이 now 이하인 끝나지 않은 탈퇴 saga — 잠그지 않는다. 다시 보낼 시각이 이른 순으로 limit개
    List<SagaInstance> loadDueAccountDeletions(LocalDateTime now, int limit);
}
