package com.runiverse.running_service.application.running.common;

import com.runiverse.running_service.application.common.port.out.ExistsUserPort;
import com.runiverse.running_service.application.match.common.MatchRoomChangedEvent;
import com.runiverse.running_service.application.match.common.RoomChatPresenceWriter;
import com.runiverse.running_service.application.match.common.RoomInfoAssembler;
import com.runiverse.running_service.application.match.port.out.LockMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.LockMatchRoomPort;
import com.runiverse.running_service.application.match.port.out.MatchCooldownPort;
import com.runiverse.running_service.application.match.port.out.MatchStreamEvent;
import com.runiverse.running_service.application.match.port.out.UpdateMatchApplicationPort;
import com.runiverse.running_service.application.match.port.out.UpdateMatchRoomPort;
import com.runiverse.running_service.application.running.exception.RunningResultNotApplicableException;
import com.runiverse.running_service.application.running.port.out.RunningRecordOwner;
import com.runiverse.running_service.application.running.port.out.RunningRecordReplica;
import com.runiverse.running_service.application.running.port.out.SaveRunningRecordReplicaPort;
import com.runiverse.running_service.application.user.port.out.ExistsOnboardingPort;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.RunningPlayer;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.record.RunningRecord;
import com.runiverse.running_service.domain.running.record.RunningRecord.SegmentDraft;
import com.runiverse.running_service.domain.running.record.RunningRecord.SplitDraft;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

// 세션이 확정한 참가자 결과를 메인 사본에 적는다(architecture 「메인 사본과 반영」 2–9, D-111 · D-112).
// 트랜잭션은 부르는 쪽 것이다 — 결과 토픽 핸들러 · 탈퇴 정리 완료(14-6) · 대조가 inbox 기록과 같은 트랜잭션에서 부른다.
// 몇 번을 받아도, 어느 서버가 받아도 같은 사본이 남아야 한다 — 참가 행을 잠그고, 이미 끝난 참가자면 기록 사본만 넣고 멈춘다.
// 쓸 수 없는 결과(참가 행 없음 · 번호 주인 다름 · 내용 위반)는 예외로 올려 보관되게 한다 — 사본은 한 번 잘못 들어가면 고칠 길이 없다
@Slf4j
@Component
@RequiredArgsConstructor
public class ParticipantResultApplier {

    private final LockMatchApplicationPort lockMatchApplicationPort;
    private final LockMatchRoomPort lockMatchRoomPort;
    private final SaveRunningRecordReplicaPort saveRunningRecordReplicaPort;
    private final UpdateMatchApplicationPort updateMatchApplicationPort;
    private final UpdateMatchRoomPort updateMatchRoomPort;
    private final MatchCooldownPort matchCooldownPort;
    private final RunningAvgPaceRecalculator runningAvgPaceRecalculator;
    private final ExistsUserPort existsUserPort;
    private final ExistsOnboardingPort existsOnboardingPort;
    private final RoomChatPresenceWriter roomChatPresenceWriter;
    private final RoomInfoAssembler roomInfoAssembler;
    private final ApplicationEventPublisher eventPublisher;

    public void apply(ParticipantResult result) {
        RunningRoomId roomId = result.runningRoomId();
        UserId userId = result.userId();
        // 2. 내용 검사는 잠그기 전에 한다 — 쓸 수 없는 결과로 잠금을 잡지 않는다
        validateContent(result);
        // 2. 참가 → 방 순서로 잠근다 — 취소 · 탈퇴 정산과 같은 순서라 교착이 없다
        RunningPlayer player = lockMatchApplicationPort.lockInRoom(roomId, userId)
                .orElseThrow(() -> notApplicable("참가 행이 없다", result));
        RunningPlayerId playerId = player.getRunningPlayerId().orElseThrow();
        if (playerId.value() != result.runningPlayerId()) {
            throw notApplicable("참가 번호가 다르다 - lockedPlayerId=" + playerId.value(), result);
        }
        RunningRoom room = lockMatchRoomPort.lockById(roomId)
                .orElseThrow(() -> notApplicable("방이 없다", result));

        // 3. 기록 사본은 참가자가 끝났어도 넣는다 — 같은 번호면 건너뛴다
        result.findRecord().ifPresent(record -> insertRecord(record, result));
        // 4. 다시 온 결과 · 정리 완료와 겹친 결과 — 상태 · 자리 · 방은 처음 반영이 이미 적었다(D-93)
        if (player.getStatus().isTerminal()) {
            log.info("[러닝] 결과 반영 건너뜀: 이미 끝난 참가자 - roomId={}, userId={}, runningPlayerId={}, "
                    + "playerStatus={}", roomId.value(), userId.value(), playerId.value(), player.getStatus());
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        updateMatchApplicationPort.writeResultStatus(playerId, result.finalStatus(), now);
        // 탈퇴한 사용자면 그 사용자에 딸린 단계(평균 페이스 · 쿨다운 · 초대 · 채팅)만 건너뛴다 — 사본 · 상태 · 방은 적는다
        boolean userExists = existsUserPort.existsById(userId);
        if (!userExists) {
            log.info("[러닝] 결과 반영 일부 건너뜀: 탈퇴한 사용자 - roomId={}, userId={}",
                    roomId.value(), userId.value());
        }
        // 5. 기록 넣기를 건너뛰었어도 다시 계산한다 — 사본에서 내는 값이라 같다
        if (userExists && result.findRecord().isPresent()) {
            recalculateAvgPace(roomId, userId);
        }
        // 6. 자리를 풀기 전에 건다 — Redis는 바로 보이고 자리는 커밋 때 풀려, '풀렸는데 쿨다운 없음'이 없다(I6)
        if (userExists) {
            result.findCooldownUntil().ifPresent(until -> matchCooldownPort.extendUntil(userId, until));
        }
        // 7.
        updateMatchApplicationPort.releaseSeat(roomId, userId, playerId, now);
        // 8.
        if (userExists && result.endReason().leavesRoom()) {
            leaveRoom(room, userId, result.roomStatus(), now);
        }
        // 9.
        closeRoom(room, result, now);
        log.info("[러닝] 결과 반영 성공 - roomId={}, userId={}, endReason={}, finalStatus={}, runningRecordId={}",
                roomId.value(), userId.value(), result.endReason(), result.finalStatus(),
                result.findRecord().map(RunningRecordReplica::runningRecordId).orElse(null));
    }

    // 기록 · 조각은 받은 번호, 구간은 기록을 새로 넣었을 때만 — 다시 받으면 구간이 두 번 들어간다
    private void insertRecord(RunningRecordReplica record, ParticipantResult result) {
        boolean inserted = saveRunningRecordReplicaPort.insertRecordIfAbsent(record);
        if (!inserted) {
            RunningRecordOwner owner = saveRunningRecordReplicaPort.loadRecordOwner(record.runningRecordId())
                    .orElseThrow(() -> notApplicable("기록 번호의 주인을 찾지 못했다 - runningRecordId="
                            + record.runningRecordId(), result));
            if (!owner.equals(new RunningRecordOwner(result.runningRoomId(), result.userId()))) {
                throw notApplicable("기록 번호의 주인이 다르다 - runningRecordId=" + record.runningRecordId()
                        + ", ownerRoomId=" + owner.runningRoomId().value(), result);
            }
        }
        saveRunningRecordReplicaPort.insertSegmentsIfAbsent(record);
        // 넣은 행 수와 상관없이 본다 — 조각 하나만 남의 것이어도 구간이 남의 기록에 붙는다
        List<Long> segmentIds = record.segments().stream()
                .map(RunningRecordReplica.Segment::runningSegmentId)
                .toList();
        Map<Long, Long> segmentRecordIds = saveRunningRecordReplicaPort.loadSegmentRecordIds(segmentIds);
        for (Long segmentId : segmentIds) {
            if (!Long.valueOf(record.runningRecordId()).equals(segmentRecordIds.get(segmentId))) {
                throw notApplicable("조각이 이 기록의 것이 아니다 - runningSegmentId=" + segmentId, result);
            }
        }
        if (inserted) {
            saveRunningRecordReplicaPort.insertSplits(record);
        }
    }

    // 온보딩 행이 없으면 저장에서 예외가 나 결과 전체가 보관된다 — 이 단계만 건너뛴다(D-111 1)
    private void recalculateAvgPace(RunningRoomId roomId, UserId userId) {
        if (!existsOnboardingPort.existsByUserId(userId)) {
            log.warn("[러닝] 평균 페이스 다시 계산 건너뜀: 온보딩 없음 - roomId={}, userId={}",
                    roomId.value(), userId.value());
            return;
        }
        runningAvgPaceRecalculator.recalculate(userId);
    }

    // 확정 뒤 이탈 · 탈퇴 정산 — 채팅 멤버는 자리 · 연결에서 계산되므로 줄만 남긴다(커밋 뒤 발행, D-112 9)
    private void leaveRoom(RunningRoom room, UserId userId, ResultRoomStatus roomStatus, LocalDateTime now) {
        RunningRoomId roomId = room.getRunningRoomId().orElseThrow();
        updateMatchRoomPort.markInvitationLeft(roomId, userId, now);
        // 시작되면 대기방 채팅이 닫힌다 — 사본은 시작됨을 몰라 시각으로 본다
        if (room.getStatus() == RunningRoomStatus.MATCHED && now.isBefore(room.getStartAt())) {
            roomChatPresenceWriter.left(room, userId);
            // 남은 참가자의 명단을 갱신한다 — 자리는 이미 풀려 나간 사람이 빠진다. 방이 닫혔으면 받을 사람이 없다
            if (roomStatus.closedStatus().isEmpty()) {
                eventPublisher.publishEvent(new MatchRoomChangedEvent(
                        MatchStreamEvent.updated(roomInfoAssembler.assemble(room))));
            }
        }
    }

    // 끝 상태는 되돌리지 않는다 — 끝 상태끼리 다르면 그대로 두고 알린다. 인원 · 평균은 확정 뒤 바꾸지 않는다
    private void closeRoom(RunningRoom room, ParticipantResult result, LocalDateTime now) {
        Optional<RunningRoomStatus> closed = result.roomStatus().closedStatus();
        if (closed.isEmpty()) {
            return;
        }
        if (room.getStatus().isTerminal()) {
            if (room.getStatus() != closed.get()) {
                log.warn("[러닝] 방 상태 반영 건너뜀: 이미 다른 끝 상태 - roomId={}, roomStatus={}, resultRoomStatus={}",
                        result.runningRoomId().value(), room.getStatus(), closed.get());
            }
            return;
        }
        updateMatchRoomPort.closeIfOpen(result.runningRoomId(), closed.get(), result.roomClosedAt(), now);
    }

    // 형식은 매퍼가 봤다 — 여기서는 14-6 · 대조도 함께 쓰는 내용 검사를 한다(D-112 5)
    private static void validateContent(ParticipantResult result) {
        Optional<RunningRecordReplica> found = result.findRecord();
        if (found.isEmpty()) {
            return;
        }
        if (!result.finalStatus().hasStartedRunning()) {
            throw notApplicable("기록이 있는데 달리기를 시작하지 않은 최종 상태다 - finalStatus="
                    + result.finalStatus(), result);
        }
        RunningRecordReplica record = found.get();
        Map<Long, RunningRecordReplica.Segment> segments = record.segments().stream()
                .collect(Collectors.toMap(RunningRecordReplica.Segment::runningSegmentId, Function.identity()));
        for (RunningRecordReplica.Split split : record.splits()) {
            if (!segments.containsKey(split.runningSegmentId())) {
                throw notApplicable("구간의 조각이 결과에 없다 - runningSegmentId=" + split.runningSegmentId(), result);
            }
        }
        restoreRecord(record, segments);
        validateRouteIndexes(record, segments, result);
    }

    // 도메인 규칙(조각 · 구간 번호 연속, 경로 이음, 구간 시각 · 기간)을 복원으로 본다 — 어기면 도메인 예외로 보관된다
    private static void restoreRecord(RunningRecordReplica record, Map<Long, RunningRecordReplica.Segment> segments) {
        RunningRecord.restore(record.runningRecordId())
                .runningRoomId(record.runningRoomId().value())
                .userId(record.userId().value())
                .avgPace(record.avgPace())
                .totalDistance(record.totalDistance())
                .totalDuration(record.totalDuration())
                .totalCalories(record.totalCalories())
                .gpsTrackKey(record.gpsTrackKey())
                .segments(record.segments().stream()
                        .map(segment -> new SegmentDraft(segment.segmentNumber(), segment.routePolyline()))
                        .toList())
                .startAt(record.startAt())
                .endAt(record.endAt())
                .weatherCode(record.weatherCode())
                .temperature(record.temperature())
                .avgCadence(record.avgCadence())
                .totalElevationGain(record.totalElevationGain())
                .splits(record.splits().stream()
                        .map(split -> new SplitDraft(null, split.splitNumber(),
                                segments.get(split.runningSegmentId()).segmentNumber(), split.avgPace(),
                                split.distance(), split.duration(), split.routeStartIndex(), split.routeEndIndex(),
                                split.startAt(), split.endAt(), split.calories(), split.avgCadence(),
                                split.elevationChange()))
                        .toList())
                .build();
    }

    // 구간 인덱스는 그 조각 polyline의 좌표 번호다 — 점 수 밖이면 6-1 · 6-2가 그 사용자 경로를 자를 때마다 실패한다
    private static void validateRouteIndexes(RunningRecordReplica record,
                                             Map<Long, RunningRecordReplica.Segment> segments,
                                             ParticipantResult result) {
        Map<Long, Integer> pointCounts = segments.values().stream()
                .collect(Collectors.toMap(RunningRecordReplica.Segment::runningSegmentId,
                        segment -> PolylineDecoder.decode(segment.routePolyline()).size()));
        for (RunningRecordReplica.Split split : record.splits()) {
            int pointCount = pointCounts.get(split.runningSegmentId());
            if (split.routeEndIndex() >= pointCount) {
                throw notApplicable("구간 인덱스가 조각 경로 점 수 밖이다 - splitNumber=" + split.splitNumber()
                        + ", routeEndIndex=" + split.routeEndIndex() + ", pointCount=" + pointCount, result);
            }
        }
    }

    private static RunningResultNotApplicableException notApplicable(String reason, ParticipantResult result) {
        return new RunningResultNotApplicableException(reason + " - roomId=" + result.runningRoomId().value()
                + ", userId=" + result.userId().value() + ", runningPlayerId=" + result.runningPlayerId());
    }
}
