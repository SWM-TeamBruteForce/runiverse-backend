package com.runiverse.running_session.application.running.port.out;

import com.runiverse.running_session.domain.running.record.RunningRecord;

public interface CreateRunningRecordPort {

    // 기록과 구간을 한 애그리거트로 저장한다 — 구간은 RunningRecord 안에 있다.
    // 매겨진 번호를 돌려준다 — 참가자 결과(14-3)가 기록 · 조각 번호를 그대로 싣는다(메인 사본이 같은 번호를 쓴다, D-90)
    CreatedRunningRecord create(RunningRecord record);
}
