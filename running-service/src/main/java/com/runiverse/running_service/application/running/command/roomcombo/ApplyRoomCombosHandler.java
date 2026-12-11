package com.runiverse.running_service.application.running.command.roomcombo;

import com.runiverse.running_service.application.common.port.out.RecordInboxEventPort;
import com.runiverse.running_service.application.running.common.PolylineDecoder;
import com.runiverse.running_service.application.running.common.ReplicaLagRecorder;
import com.runiverse.running_service.application.running.exception.RunningResultNotApplicableException;
import com.runiverse.running_service.application.running.port.in.ApplyRoomCombosUsecase;
import com.runiverse.running_service.application.running.port.out.ReplicaEvent;
import com.runiverse.running_service.application.running.port.out.RunningComboReplica;
import com.runiverse.running_service.application.running.port.out.SaveRunningComboReplicaPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

// 방 콤보 사본 — 도메인을 거치지 않고 받은 값을 그대로 넣는다(D-111 7). 확인은 '경로 점 수 = 콤보 횟수' 하나다.
// 어긋난 콤보가 하나라도 있으면 메시지 전체를 보관으로 보낸다 — 그 건만 빼면 아무도 모르게 사라진다
@Slf4j
@Component
@RequiredArgsConstructor
public class ApplyRoomCombosHandler implements ApplyRoomCombosUsecase {

    private final RecordInboxEventPort recordInboxEventPort;
    private final SaveRunningComboReplicaPort saveRunningComboReplicaPort;
    private final ReplicaLagRecorder replicaLagRecorder;

    @Override
    @Transactional
    public void handle(ApplyRoomCombosCommand command) {
        long roomId = command.runningRoomId().value();
        // 쓸 수 없는 메시지는 inbox에 남기기 전에 거른다 — 예외가 나면 트랜잭션째 롤백되지만 순서를 읽기 쉽게.
        // 계약 위반이라 반영 지연에도 넣지 않는다(보관 알람이 본다)
        command.combos().forEach(combo -> validateRoute(combo, roomId));
        // 같은 이벤트가 다시 오면 여기서 끝난다. 새 id로 다시 온 같은 콤보는 자연키가 거른다
        if (!recordInboxEventPort.recordIfAbsent(command.topic(), command.eventId(), String.valueOf(roomId),
                command.summary())) {
            log.info("[러닝] 방 콤보 반영 건너뜀: 이미 처리한 이벤트 - roomId={}, eventId={}",
                    roomId, command.eventId());
            return;
        }
        // 반영 지연은 트랜잭션이 끝난 뒤 남긴다 — 넣다가 롤백되면 실패로 센다
        replicaLagRecorder.recordOnCompletion(ReplicaEvent.ROOM_COMBOS, command.occurredAt());
        saveRunningComboReplicaPort.insertIfAbsent(command.runningRoomId(), command.combos());
        log.info("[러닝] 방 콤보 반영 성공 - roomId={}, itemCount={}", roomId, command.combos().size());
    }

    // 경로가 있으면 점 하나가 콤보 한 번이다(api-spec 14-4) — 6-1 · 6-2가 이 점으로 콤보 위치를 그린다
    private static void validateRoute(RunningComboReplica combo, long roomId) {
        validatePointCount(combo.firstRoutePolyline(), combo, roomId);
        validatePointCount(combo.secondRoutePolyline(), combo, roomId);
    }

    private static void validatePointCount(String polyline, RunningComboReplica combo, long roomId) {
        if (polyline == null) {
            return;
        }
        int pointCount = PolylineDecoder.decode(polyline).size();
        if (pointCount != combo.comboCount()) {
            throw new RunningResultNotApplicableException("콤보 경로 점 수가 콤보 횟수와 다르다 - roomId=" + roomId
                    + ", firstUserId=" + combo.firstUserId().value() + ", secondUserId=" + combo.secondUserId().value()
                    + ", segmentNumber=" + combo.segmentNumber() + ", comboCount=" + combo.comboCount()
                    + ", pointCount=" + pointCount);
        }
    }
}
