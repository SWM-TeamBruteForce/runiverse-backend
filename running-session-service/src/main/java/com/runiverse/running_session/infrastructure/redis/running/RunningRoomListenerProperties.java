package com.runiverse.running_session.infrastructure.redis.running;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

// 메인과 같은 값 이름이다
@ConfigurationProperties(prefix = "running-room-listener")
@Validated
public record RunningRoomListenerProperties(
        // 러닝 방 채널 메시지를 동시에 처리하는 스레드 수 — 같은 서버의 방 사람(최대 4명)에게 WS로 보내는 짧은 일이다
        @NotNull @Positive Integer threads,
        // 스레드가 모두 바쁠 때 기다리는 메시지 수 — 끝내기 몰림 같은 순간 몰림을 몇 초 흡수한다
        @NotNull @Positive Integer queueCapacity,
        // 다시 오지 않는 메시지(FINISHED · SUPERSEDE) 줄의 스레드 수 — 러너당 몇 번이라 작게 둔다(D-87)
        @NotNull @Positive Integer controlThreads,
        // 그 줄의 대기 수 — 넘치면 옛 소켓이 남으니 넉넉히 비어 있게 둔다
        @NotNull @Positive Integer controlQueueCapacity
) {
}
