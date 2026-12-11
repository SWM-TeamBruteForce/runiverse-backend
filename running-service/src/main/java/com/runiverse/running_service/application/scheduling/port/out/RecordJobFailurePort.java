package com.runiverse.running_service.application.scheduling.port.out;

import com.runiverse.running_service.domain.scheduling.vo.ScheduledJobId;

public interface RecordJobFailurePort {

    // 실패를 하나 올리고 올린 뒤 값을 돌려준다. 실행이 롤백된 뒤라 자기 트랜잭션에서 쓴다
    int recordFailure(ScheduledJobId scheduledJobId);
}
