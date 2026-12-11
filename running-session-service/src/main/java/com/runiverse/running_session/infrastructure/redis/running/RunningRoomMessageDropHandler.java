package com.runiverse.running_session.infrastructure.redis.running;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;

import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Collectors;

// 러닝 방 채널의 대기 줄이 꽉 차면 메시지를 버린다(F7, D-66 · D-87) — 메인과 같다.
// 받는 스레드가 대신 처리하면(CallerRuns) 받기가 밀려 Redis가 구독 버퍼 한도를 넘긴 구독자를 끊고,
// 그 서버는 모든 방 메시지를 한꺼번에 잃는다 — 그래서 두 줄 모두 버린다.
// 큰 줄(replaceable)은 다음 배치가 덮어써 WARN, 작은 줄(control)은 다시 오지 않는 메시지라 ERROR다.
// 넘칠 때는 초당 수백 건이라 건마다 로그를 남기면 로그가 먼저 무너진다 — 모아서 남기고, 정확한 총량은 카운터가 센다.
// 로그에는 원인을 가를 값을 싣는다: completedSinceLog가 크면 양이 많은 것, 작고 busyAt이 전송이면 막힌 것이다
@Slf4j
public class RunningRoomMessageDropHandler implements RejectedExecutionHandler {

    public static final String DROPPED = "runiverse.running.room.dropped";
    private static final String UNKNOWN = "unknown";
    private static final long LOG_INTERVAL_MILLIS = 10_000;
    private static final int BUSY_FRAMES = 3;
    private static final String APP_PACKAGE = "com.runiverse.";

    private final RunningRoomLane lane;
    private final int queueCapacity;
    private final MeterRegistry meterRegistry;
    private final LongSupplier clock;
    private final Supplier<String> busyProbe;
    // 지난 로그 이후 값들 — 인스턴스 메모리다. 재시작하면 사라지지만 총량은 카운터에 남는다
    private final Map<String, AtomicLong> droppedSinceLog = new ConcurrentHashMap<>();
    private final AtomicLong lastLoggedAt;
    private final AtomicLong completedAtLastLog = new AtomicLong();
    private final AtomicReference<RunningRoomTask> lastDropped = new AtomicReference<>();

    public RunningRoomMessageDropHandler(RunningRoomLane lane, int queueCapacity, MeterRegistry meterRegistry) {
        this(lane, queueCapacity, meterRegistry, System::currentTimeMillis, () -> busyAt(lane));
    }

    // 시각과 막힌 위치(스레드 덤프)를 바꿔 끼우는 것은 테스트뿐이다
    public RunningRoomMessageDropHandler(RunningRoomLane lane, int queueCapacity, MeterRegistry meterRegistry,
                                         LongSupplier clock, Supplier<String> busyProbe) {
        this.lane = lane;
        this.queueCapacity = queueCapacity;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
        this.busyProbe = busyProbe;
        // 첫 번째로 버린 순간 바로 한 줄 남긴다 — 넘치기 시작한 시각이 보여야 한다
        this.lastLoggedAt = new AtomicLong(clock.getAsLong() - LOG_INTERVAL_MILLIS);
    }

    @Override
    public void rejectedExecution(Runnable task, ThreadPoolExecutor pool) {
        RunningRoomTask roomTask = task instanceof RunningRoomTask t ? t : null;
        String event = roomTask == null ? UNKNOWN : roomTask.event();
        // 같은 이름은 태그 key 구성이 같아야 한다 — 방 일이 아니어도 event를 비우지 않는다
        meterRegistry.counter(DROPPED, "lane", lane.tag(), "event", event).increment();
        if (pool.isShutdown()) {
            return;   // 서버가 꺼지는 중이다 — 남은 메시지를 버리는 것이 정상이다
        }
        droppedSinceLog.computeIfAbsent(event, key -> new AtomicLong()).incrementAndGet();
        if (roomTask != null) {
            lastDropped.set(roomTask);
        }
        long now = clock.getAsLong();
        long last = lastLoggedAt.get();
        // 여러 스레드가 동시에 와도 한 스레드만 남긴다
        if (now - last >= LOG_INTERVAL_MILLIS && lastLoggedAt.compareAndSet(last, now)) {
            log(pool);
        }
    }

    private void log(ThreadPoolExecutor pool) {
        Map<String, Long> byEvent = new TreeMap<>();
        droppedSinceLog.forEach((event, count) -> {
            long value = count.getAndSet(0);
            if (value > 0) {
                byEvent.put(event, value);
            }
        });
        long droppedCount = byEvent.values().stream().mapToLong(Long::longValue).sum();
        long completed = pool.getCompletedTaskCount();
        long completedSinceLog = completed - completedAtLastLog.getAndSet(completed);
        String busyAt = busyProbe.get();
        if (lane == RunningRoomLane.CONTROL) {
            RunningRoomTask last = lastDropped.get();
            log.error("[러닝] 방 채널 메시지 전달 건너뜀: 대기 줄 가득 참 - lane={}, droppedCount={}, droppedByEvent={}, "
                            + "lastRoomId={}, lastEvent={}, queueSize={}, queueCapacity={}, activeThreads={}, poolSize={}, "
                            + "completedSinceLog={}, busyAt={}",
                    lane.tag(), droppedCount, byEvent,
                    last == null ? null : last.roomId(), last == null ? UNKNOWN : last.event(),
                    pool.getQueue().size(), queueCapacity, pool.getActiveCount(), pool.getPoolSize(),
                    completedSinceLog, busyAt);
            return;
        }
        log.warn("[러닝] 방 채널 메시지 전달 건너뜀: 대기 줄 가득 참 - lane={}, droppedCount={}, droppedByEvent={}, "
                        + "queueSize={}, queueCapacity={}, activeThreads={}, poolSize={}, completedSinceLog={}, busyAt={}",
                lane.tag(), droppedCount, byEvent, pool.getQueue().size(), queueCapacity,
                pool.getActiveCount(), pool.getPoolSize(), completedSinceLog, busyAt);
    }

    // 일하는 중인 이 줄 스레드 하나가 멈춘 곳 — 스택 맨 위 몇 칸과 우리 코드의 첫 칸.
    // 맨 위는 JDK 안(소켓 쓰기 · 잠금 대기)이라 어디서 불렀는지는 우리 코드 칸이 알려 준다.
    // 대기 줄에서 기다리는(쉬는) 스레드는 건너뛴다. 스레드 덤프라 10초에 한 번, 넘칠 때만 뜬다
    private static String busyAt(RunningRoomLane lane) {
        return Thread.getAllStackTraces().entrySet().stream()
                .filter(entry -> entry.getKey().getName().startsWith(lane.threadNamePrefix()))
                .map(Map.Entry::getValue)
                .filter(stack -> stack.length > 0 && !isIdle(stack))
                .findFirst()
                .map(RunningRoomMessageDropHandler::describe)
                .orElse("none");
    }

    private static String describe(StackTraceElement[] stack) {
        String top = Arrays.stream(stack)
                .limit(BUSY_FRAMES)
                .map(RunningRoomMessageDropHandler::frame)
                .collect(Collectors.joining(" <- "));
        return Arrays.stream(stack)
                .filter(frame -> frame.getClassName().startsWith(APP_PACKAGE))
                .filter(frame -> !frame.getClassName().equals(RunningRoomTask.class.getName()))
                .findFirst()
                .map(frame -> top + " @ " + frame(frame))
                .orElse(top);
    }

    private static String frame(StackTraceElement frame) {
        return simpleName(frame.getClassName()) + "." + frame.getMethodName();
    }

    private static boolean isIdle(StackTraceElement[] stack) {
        return Arrays.stream(stack).anyMatch(frame ->
                frame.getMethodName().equals("getTask")
                        && frame.getClassName().equals(ThreadPoolExecutor.class.getName()));
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }
}
