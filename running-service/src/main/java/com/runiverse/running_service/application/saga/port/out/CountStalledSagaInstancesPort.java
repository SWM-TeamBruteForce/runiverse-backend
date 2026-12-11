package com.runiverse.running_service.application.saga.port.out;

import java.time.LocalDateTime;

public interface CountStalledSagaInstancesPort {

    // createdBefore 전에 접수했는데 아직 끝나지 않은 탈퇴 saga 수
    long countAccountDeletionsCreatedBefore(LocalDateTime createdBefore);
}
