package com.runiverse.running_service.infrastructure.redis.running;

// 러닝 방 채널 메시지가 서는 줄 — 버려도 다음 배치가 덮어쓰는지로 가른다(D-87)
public enum RunningRoomLane {
    // 진행·콤보·일시정지·재개·끊김 — 다음 배치가 덮어써 몰릴 때 버린다
    REPLACEABLE("replaceable", "room-replace-"),
    // FINISHED·SUPERSEDE — 다시 오지 않는다. 버리면 상대 화면이 틀린 채 남거나 옛 소켓이 남는다
    CONTROL("control", "room-control-");

    private final String tag;
    private final String threadNamePrefix;

    RunningRoomLane(String tag, String threadNamePrefix) {
        this.tag = tag;
        this.threadNamePrefix = threadNamePrefix;
    }

    // 메트릭 태그 값
    public String tag() {
        return tag;
    }

    // 리눅스는 스레드 이름을 15자까지만 둔다(/proc comm) — 번호까지 그 안에 들게 짧게 짓는다
    public String threadNamePrefix() {
        return threadNamePrefix;
    }
}
