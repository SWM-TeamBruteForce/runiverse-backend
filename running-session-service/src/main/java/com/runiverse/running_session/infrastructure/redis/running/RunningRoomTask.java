package com.runiverse.running_session.infrastructure.redis.running;

import lombok.extern.slf4j.Slf4j;

// 방 채널 메시지 한 건을 처리하는 일. 버리는 쪽(RunningRoomMessageDropHandler)이 무엇을 버리는지
// 남길 수 있게 종류와 방을 들고 다닌다. event는 메트릭 태그 값이라 정해진 값만 쓴다
@Slf4j
public final class RunningRoomTask implements Runnable {

    private final String event;
    private final Long roomId;
    private final Runnable work;

    public RunningRoomTask(String event, Long roomId, Runnable work) {
        this.event = event;
        this.roomId = roomId;
        this.work = work;
    }

    public String event() {
        return event;
    }

    public Long roomId() {
        return roomId;
    }

    // 풀 스레드에서 던지면 스레드가 죽고 로그 형식이 흐트러진다 — 리스너를 컨테이너가 부를 때 컨테이너가 잡던 몫이다
    @Override
    public void run() {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.error("[러닝] 방 채널 메시지 처리 실패: 처리하지 못한 예외 - roomId={}, event={}", roomId, event, e);
        }
    }
}
