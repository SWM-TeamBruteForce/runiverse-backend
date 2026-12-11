package com.runiverse.running_session.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

// 강제 종료 워커 — 러너마다 끝내기(S3 · 날씨)를 돌리는 작은 전용 풀이다(D-83, 메인 AsyncConfig와 같은 값)
@Slf4j
@Configuration
public class ForceFinishExecutorConfig {

    private static final int FORCE_FINISH_THREADS = 4;
    private static final int FORCE_FINISH_QUEUE_CAPACITY = 100;
    private static final int FORCE_FINISH_SHUTDOWN_WAIT_SECONDS = 20;

    // 이름으로만 쓰이게 둔다 — 실행기를 모두 주입받는 설정이 이 풀에 매이지 않게
    @Bean(defaultCandidate = false)
    public ThreadPoolTaskExecutor forceFinishExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(FORCE_FINISH_THREADS);
        executor.setMaxPoolSize(FORCE_FINISH_THREADS);
        executor.setQueueCapacity(FORCE_FINISH_QUEUE_CAPACITY);
        executor.setThreadNamePrefix("force-finish-");
        // 넘치면 버린다 — 강제 종료 예약이 1분 뒤로 다시 걸려 있어 다음 알람이 다시 넣는다
        executor.setRejectedExecutionHandler((task, pool) -> {
            if (pool.isShutdown()) {
                log.warn("[러닝] 강제 종료 러너 처리 건너뜀: 종료 중");
                return;
            }
            log.warn("[러닝] 강제 종료 러너 처리 건너뜀: 대기 줄 가득 참 - queueCapacity={}",
                    FORCE_FINISH_QUEUE_CAPACITY);
        });
        // 배포 때 진행 중인 끝내기는 마치고 내린다 — 못 마친 러너는 다음 알람이 다른 인스턴스에서 다시 한다
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(FORCE_FINISH_SHUTDOWN_WAIT_SECONDS);
        return executor;
    }
}
