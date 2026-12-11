package com.runiverse.running_service.application.running.port.out;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

// 세션 결과의 기록 사본을 넣는다 — 갱신 · 삭제는 없다. 반영 트랜잭션 안에서 부른다.
// 같은 번호가 있으면 넣지 않는다 — 다시 받은 결과가 예외 없이 지나가게 한다(INSERT … ON CONFLICT (번호) DO NOTHING)
public interface SaveRunningRecordReplicaPort {

    // 기록 행 — 넣었으면 true, 같은 번호가 이미 있으면 false
    boolean insertRecordIfAbsent(RunningRecordReplica record);

    // 그 번호의 기록이 누구 것인지 — 없으면 empty
    Optional<RunningRecordOwner> loadRecordOwner(long runningRecordId);

    // 조각 행 — 같은 번호는 건너뛴다
    void insertSegmentsIfAbsent(RunningRecordReplica record);

    // 조각 번호마다 그 조각의 기록 번호 — 없는 번호는 결과에 없다
    Map<Long, Long> loadSegmentRecordIds(Collection<Long> runningSegmentIds);

    // 10 m 구간 — 메인 번호로 새로 넣는다. 기록을 새로 넣었을 때만 부른다(다시 받으면 두 번 들어간다)
    void insertSplits(RunningRecordReplica record);
}
