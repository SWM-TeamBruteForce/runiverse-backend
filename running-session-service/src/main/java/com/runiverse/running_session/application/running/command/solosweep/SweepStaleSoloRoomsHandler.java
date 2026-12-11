package com.runiverse.running_session.application.running.command.solosweep;

import com.runiverse.running_session.application.running.command.forcefinish.ForceFinishRunningRoomCommand;
import com.runiverse.running_session.application.running.port.in.ForceFinishRunningRoomUsecase;
import com.runiverse.running_session.application.running.port.in.SweepStaleSoloRoomsUsecase;
import com.runiverse.running_session.application.running.port.out.LoadStaleSoloRoomsPort;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

// 혼자 달리기에는 강제 종료 예약이 없다 — 시작 + 6시간이 지나도 닫히지 않은 방을 주기적으로 찾아 강제 종료와 같게 닫는다(D-122).
// 시작하지 않은 참가는 노쇼(제재 없음), 뛰던 사람은 워커가 끝내기(forced=true)로 끝낸다.
// 트랜잭션은 열지 않는다 — 강제 종료가 방마다 자기 트랜잭션을 열어 한 방의 실패가 다른 방을 되돌리지 않고, 워커는 그 커밋 뒤에 돈다.
// 인스턴스마다 돌지만 방 잠금 · 끝내기 임대가 한 번만 통과시킨다. 다시 걸 예약이 없어 남은 러너는 다음 주기가 다시 본다
@Slf4j
@Service
@RequiredArgsConstructor
public class SweepStaleSoloRoomsHandler implements SweepStaleSoloRoomsUsecase {

    private final LoadStaleSoloRoomsPort loadStaleSoloRoomsPort;
    private final ForceFinishRunningRoomUsecase forceFinishRunningRoomUsecase;
    private final SoloSweepProperties properties;

    @Override
    public void sweep() {
        List<RunningRoomId> stale = loadStaleSoloRoomsPort.loadStale(
                LocalDateTime.now().minus(properties.offset()), properties.batchSize());
        if (stale.isEmpty()) {
            return;
        }
        log.info("[러닝] 혼자 달리기 청소 시작 - staleRoomCount={}", stale.size());
        for (RunningRoomId roomId : stale) {
            try {
                // 다시 걸 시각은 버린다 — 예약이 아니라 다음 주기가 다시 본다
                forceFinishRunningRoomUsecase.handle(new ForceFinishRunningRoomCommand(roomId.value()));
            } catch (RuntimeException e) {
                // 한 방이 터져도 나머지는 돈다 — 그 방은 닫히지 않아 다음 주기에 다시 온다
                log.warn("[러닝] 혼자 달리기 청소 실패: 다음 주기에서 다시 - roomId={}", roomId.value(), e);
            }
        }
    }
}
