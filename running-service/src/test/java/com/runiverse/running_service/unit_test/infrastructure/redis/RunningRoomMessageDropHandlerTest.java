package com.runiverse.running_service.unit_test.infrastructure.redis;

import com.runiverse.running_service.infrastructure.redis.running.RunningRoomLane;
import com.runiverse.running_service.infrastructure.redis.running.RunningRoomMessageDropHandler;
import com.runiverse.running_service.infrastructure.redis.running.RunningRoomTask;

import ch.qos.logback.classic.Level;
import com.runiverse.running_service.support.LogCapture;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

@DisplayName("러닝 방 채널 메시지 버림 단위 테스트")
class RunningRoomMessageDropHandlerTest {

    private static final int QUEUE_CAPACITY = 1;
    private static final long ROOM_ID = 42L;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final AtomicLong now = new AtomicLong(1_000_000);

    // 스레드 하나를 붙잡아 두고 대기 줄 하나를 채운다 — 그다음부터는 넘친다.
    // 막힌 위치는 스레드 덤프라 테스트에서는 고정값으로 바꿔 끼운다
    private ThreadPoolTaskExecutor saturatedExecutor(RunningRoomLane lane, CountDownLatch release)
            throws InterruptedException {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setRejectedExecutionHandler(new RunningRoomMessageDropHandler(
                lane, QUEUE_CAPACITY, registry, now::get, () -> "Sender.send"));
        executor.initialize();
        CountDownLatch started = new CountDownLatch(1);
        executor.execute(() -> {
            started.countDown();
            awaitQuietly(release);
        });
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        executor.execute(() -> { });   // 대기 줄을 채운다
        return executor;
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static RunningRoomTask task(String event) {
        return new RunningRoomTask(event, ROOM_ID, () -> { });
    }

    private double dropped(RunningRoomLane lane, String event) {
        return registry.get(RunningRoomMessageDropHandler.DROPPED)
                .tag("lane", lane.tag())
                .tag("event", event)
                .counter().count();
    }

    @Test
    @DisplayName("대기 줄이 꽉 차면 던지지 않고 버리며 줄·종류별로 센다")
    void dropsWithoutThrowing() throws InterruptedException {
        // given
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolTaskExecutor executor = saturatedExecutor(RunningRoomLane.REPLACEABLE, release);

        // when & then -> 던지면 Redis 수신 스레드로 올라가 구독이 흔들린다
        assertThatCode(() -> {
            executor.execute(task("progress"));
            executor.execute(task("progress"));
            executor.execute(task("combo"));
        }).doesNotThrowAnyException();
        assertThat(dropped(RunningRoomLane.REPLACEABLE, "progress")).isEqualTo(2.0);
        assertThat(dropped(RunningRoomLane.REPLACEABLE, "combo")).isEqualTo(1.0);
        release.countDown();
        executor.shutdown();
    }

    @Test
    @DisplayName("방 채널 일이 아니면 종류를 unknown으로 센다")
    void countsForeignTaskAsUnknown() throws InterruptedException {
        // given -> 같은 이름의 메트릭은 태그 key 구성이 같아야 한다 — 비우지 않고 정해진 값을 넣는다
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolTaskExecutor executor = saturatedExecutor(RunningRoomLane.REPLACEABLE, release);

        // when
        executor.execute(() -> { });

        // then
        assertThat(dropped(RunningRoomLane.REPLACEABLE, "unknown")).isEqualTo(1.0);
        release.countDown();
        executor.shutdown();
    }

    @Test
    @DisplayName("큰 줄은 처음 버릴 때 바로 한 줄, 그 뒤로는 10초에 한 줄만 원인 값과 함께 WARN으로 모은다")
    void logsReplaceableAggregatedOncePerInterval() throws InterruptedException {
        // given
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolTaskExecutor executor = saturatedExecutor(RunningRoomLane.REPLACEABLE, release);
        LogCapture log = LogCapture.of(RunningRoomMessageDropHandler.class);

        try {
            // when -> 첫 번째로 버림, 9초 동안 4건 더, 10초가 지나 1건
            executor.execute(task("progress"));
            now.addAndGet(1_000);
            for (int i = 0; i < 3; i++) {
                executor.execute(task("progress"));
            }
            executor.execute(task("combo"));
            now.addAndGet(9_000);
            executor.execute(task("progress"));

            // then -> 건마다 남기면 넘칠 때 초당 수백 줄이 된다. 다음 배치가 덮어써 데이터는 남아 WARN이다.
            //         completedSinceLog가 크면 양이 많은 것, 작고 busyAt이 전송이면 막힌 것이다
            assertThat(log.messages(Level.WARN)).containsExactly(
                    "[러닝] 방 채널 메시지 전달 건너뜀: 대기 줄 가득 참 - lane=replaceable, droppedCount=1, "
                            + "droppedByEvent={progress=1}, queueSize=1, queueCapacity=1, activeThreads=1, "
                            + "poolSize=1, completedSinceLog=0, busyAt=Sender.send",
                    "[러닝] 방 채널 메시지 전달 건너뜀: 대기 줄 가득 참 - lane=replaceable, droppedCount=5, "
                            + "droppedByEvent={combo=1, progress=4}, queueSize=1, queueCapacity=1, activeThreads=1, "
                            + "poolSize=1, completedSinceLog=0, busyAt=Sender.send");
            assertThat(log.messages(Level.ERROR)).isEmpty();
            // 총량은 로그와 상관없이 카운터에 다 남는다
            assertThat(dropped(RunningRoomLane.REPLACEABLE, "progress")).isEqualTo(5.0);
        } finally {
            release.countDown();
            executor.shutdown();
            log.stop();
        }
    }

    @Test
    @DisplayName("작은 줄에서 버리면 마지막으로 버린 방·종류를 담아 ERROR로 남긴다")
    void logsControlDropAsError() throws InterruptedException {
        // given -> 다시 오지 않는 메시지라 상대 화면이 틀린 채 남는다 — 서버 문제다
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolTaskExecutor executor = saturatedExecutor(RunningRoomLane.CONTROL, release);
        LogCapture log = LogCapture.of(RunningRoomMessageDropHandler.class);

        try {
            // when
            executor.execute(task("finished"));

            // then
            assertThat(log.messages(Level.ERROR)).containsExactly(
                    "[러닝] 방 채널 메시지 전달 건너뜀: 대기 줄 가득 참 - lane=control, droppedCount=1, "
                            + "droppedByEvent={finished=1}, lastRoomId=42, lastEvent=finished, queueSize=1, "
                            + "queueCapacity=1, activeThreads=1, poolSize=1, completedSinceLog=0, busyAt=Sender.send");
            assertThat(log.messages(Level.WARN)).isEmpty();
            assertThat(dropped(RunningRoomLane.CONTROL, "finished")).isEqualTo(1.0);
        } finally {
            release.countDown();
            executor.shutdown();
            log.stop();
        }
    }

    @Test
    @DisplayName("막힌 위치는 일하는 줄 스레드의 스택 맨 위와 우리 코드의 첫 칸이다")
    void reportsWhereBusyThreadIsStuck() throws InterruptedException {
        // given -> 실제 스레드 덤프를 쓴다. 줄 스레드 이름으로 찾으므로 실제 접두어를 쓴다
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix(RunningRoomLane.REPLACEABLE.threadNamePrefix());
        executor.setRejectedExecutionHandler(
                new RunningRoomMessageDropHandler(RunningRoomLane.REPLACEABLE, QUEUE_CAPACITY, registry));
        executor.initialize();
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        executor.execute(new RunningRoomTask("progress", ROOM_ID, () -> {
            started.countDown();
            awaitQuietly(release);
        }));
        assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
        executor.execute(task("progress"));
        LogCapture log = LogCapture.of(RunningRoomMessageDropHandler.class);

        try {
            // when
            executor.execute(task("progress"));

            // then -> 맨 위는 JDK 잠금 대기, 어디서 불렀는지는 우리 코드 칸(이 테스트의 대기)이 알려 준다
            assertThat(log.messages(Level.WARN)).singleElement().asString()
                    .contains("busyAt=")
                    .contains(" @ RunningRoomMessageDropHandlerTest.awaitQuietly");
        } finally {
            release.countDown();
            executor.shutdown();
            log.stop();
        }
    }

    @Test
    @DisplayName("서버가 꺼지는 중 거절한 메시지는 세기만 하고 로그는 남기지 않는다")
    void countsWithoutLoggingDuringShutdown() throws InterruptedException {
        // given
        CountDownLatch release = new CountDownLatch(1);
        ThreadPoolTaskExecutor executor = saturatedExecutor(RunningRoomLane.CONTROL, release);
        LogCapture log = LogCapture.of(RunningRoomMessageDropHandler.class);
        executor.getThreadPoolExecutor().shutdown();

        try {
            // when -> 꺼진 실행기도 거절 처리기를 부른다
            executor.execute(task("supersede"));

            // then -> 꺼지는 중 남은 메시지를 버리는 것은 정상이다. 넘침으로 울리면 배포마다 알람이 된다
            assertThat(log.messages(Level.ERROR)).isEmpty();
            assertThat(dropped(RunningRoomLane.CONTROL, "supersede")).isEqualTo(1.0);
        } finally {
            release.countDown();
            log.stop();
        }
    }
}
