package com.runiverse.running_session.application.running.common;

import com.runiverse.running_session.application.running.command.forcefinish.RunningForceFinishRequestedEvent;
import com.runiverse.running_session.application.running.exception.NotRoomPlayerException;
import com.runiverse.running_session.application.running.exception.RunningNotStartableException;
import com.runiverse.running_session.application.running.exception.RunningSessionUnavailableException;
import com.runiverse.running_session.application.running.port.out.CreateRunningRecordPort;
import com.runiverse.running_session.application.running.port.out.CreatedRunningRecord;
import com.runiverse.running_session.application.running.port.out.DeleteRunningTrackPort;
import com.runiverse.running_session.application.running.port.out.ExistsRunningRecordPort;
import com.runiverse.running_session.application.running.port.out.FinishRunningPlayerPort;
import com.runiverse.running_session.application.running.port.out.LiveRunningStatus;
import com.runiverse.running_session.application.running.port.out.LoadRunningTrackPort;
import com.runiverse.running_session.application.running.port.out.LockRunningRoomPort;
import com.runiverse.running_session.application.running.port.out.MarkRunningComboFinishedPort;
import com.runiverse.running_session.application.running.port.out.ParticipantResult.FinalizedRecord;
import com.runiverse.running_session.application.running.port.out.ParticipantResult;
import com.runiverse.running_session.application.running.port.out.PublishAccountCleanupCompletedPort;
import com.runiverse.running_session.application.running.port.out.PublishParticipantResultPort;
import com.runiverse.running_session.application.running.port.out.RecordRunningMetricPort;
import com.runiverse.running_session.application.running.port.out.RunningTrack;
import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.metric.vo.Distance;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.player.vo.Weight;
import com.runiverse.running_session.domain.running.record.RunningRecord.SplitDraft;
import com.runiverse.running_session.domain.running.record.RunningRecord;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

// 끝내기의 잠금 안 두 단계 — 판정과 확정. 각자 짧은 트랜잭션이고, 그 사이의 봉인(분석·S3·날씨)은
// RunningFinisher가 잠금 밖에서 한다(D-82). 같은 클래스 안에서 부르면 프록시를 타지 않아
// 트랜잭션이 열리지 않으므로 지휘자와 나눠 둔다.
// 메인과 다른 곳 — 참가자는 방 애그리거트의 자식이라 방 잠금 하나로 줄을 세우고, 몸무게는 참가 행에서 읽고(D-97),
// 평균 페이스 · 쿨다운은 메인이 결과를 반영할 때 한다(세션은 cooldownUntil 절대 시각만 남긴다)
@Slf4j
@Component
@RequiredArgsConstructor
public class RunningFinishSteps {

    // 목표 없는 솔로의 분석 상한 — 거리 최댓값(500km)이라 실측 트랙을 자르지 않는다. 메인 Distance.unlimited()와 같은 값
    private static final int UNLIMITED_TARGET_METERS = 500_000;

    private final LockRunningRoomPort lockRunningRoomPort;
    private final LoadRunningTrackPort loadRunningTrackPort;
    private final CreateRunningRecordPort createRunningRecordPort;
    private final ExistsRunningRecordPort existsRunningRecordPort;
    private final FinishRunningPlayerPort finishRunningPlayerPort;
    private final PublishParticipantResultPort publishParticipantResultPort;
    private final PublishAccountCleanupCompletedPort publishAccountCleanupCompletedPort;
    private final RunningComboArchiver runningComboArchiver;
    private final MarkRunningComboFinishedPort markRunningComboFinishedPort;
    private final DeleteRunningTrackPort deleteRunningTrackPort;
    private final LiveRunningStatusChanger liveRunningStatusChanger;
    private final RunningFinishProperties runningFinishProperties;
    private final TrackFilterProperties trackFilterProperties;
    private final RecordRunningMetricPort recordRunningMetricPort;
    private final ApplicationEventPublisher eventPublisher;

    // 판정 — 확정해도 되는지만 정하고 아무것도 바꾸지 않는다.
    // 목표 판정은 계산마다 잠금 안에서 한다(D-80). 분석은 이 스냅숏으로 봉인이 한다(D-82).
    // deferIfShort — 확정 거리가 목표에 못 미치면 확정하지 않고 남은 거리를 돌려준다.
    // 자동 종료와, 사용자가 다 뛰었다고 보고 누른 종료(forced=false)만 미룬다
    @Transactional
    public FinishJudgement judge(Long runningRoomId, UUID userIdValue, boolean onGoal, boolean deferIfShort) {
        UserId userId = new UserId(userIdValue);
        // 1. 방 잠금 하나로 같은 방의 시작 · 끝내기가 한 줄로 선다
        RunningRoom room = lockRunningRoomPort.lockById(new RunningRoomId(runningRoomId))
                .orElseThrow(RunningSessionUnavailableException::new);
        // 끝난 참가자도 찾아야 멱등이 된다 — 기록을 덮어쓰지 않고 트랙만 정리한 뒤 ack를 다시 보낸다
        RoomPlayer player = room.playerOf(userId).orElseThrow(NotRoomPlayerException::new);
        if (!player.isActive()) {
            deleteTrackAfterCommit(runningRoomId, userId);
            return new FinishJudgement.AlreadyFinished();
        }
        // RUNNING_START를 거치지 않은 참가자는 확정할 러닝이 없다.
        // 도메인 예외가 아니라 여기서 거른다 — 도메인 예외는 500으로 마스킹된다
        if (player.getStatus() != RunningPlayerStatus.RUNNING) {
            throw new RunningNotStartableException();
        }
        // 몸무게는 방 확정 때 값이다 — 진행 중인 참가에는 항상 있다(D-97)
        Weight weight = player.getWeight().orElseThrow();
        // 2. 마지막 수신 좌표까지로 판정한다. 멈춘 동안의 흔들림·GPS 튐·관측 못 한 이동은 먼저 걸러낸다
        RunningTrack track = loadRunningTrackPort.load(runningRoomId, userId);
        FilteredTrack filtered = TrackFilter.apply(track.points(), trackFilterProperties);
        // 유저 종료면 마지막 좌표가 얼마나 묵었는지 본다 — 길면 클라가 남은 좌표를 먼저 보내지 않은 것이다
        Long lastPointLagSec = onGoal ? null : lastPointLagSeconds(track);
        if (deferIfShort) {
            int remaining = remainingToGoal(runningRoomId, userIdValue, room, filtered, onGoal, lastPointLagSec);
            if (remaining > 0) {
                if (onGoal) {
                    recordRunningMetricPort.autoFinishChecked(false);
                } else {
                    recordRunningMetricPort.userFinishDeferred(remaining);
                }
                return new FinishJudgement.Pending(remaining);
            }
        }
        if (onGoal) {
            recordRunningMetricPort.autoFinishChecked(true);
        }
        logFilter(runningRoomId, userIdValue, onGoal, lastPointLagSec, filtered.summary());
        recordRunningMetricPort.trackFiltered(filtered.summary());
        return new FinishJudgement.Reached(track, filtered, analysisTargetMeters(room), weight.kg());
    }

    // 확정 — 봉인이 낸 재료로 기록·상태·방을 저장한다. 기록이 없으면(sealed가 empty) 상태만 확정한다.
    // 판정과 봉인 사이에 다른 종료(다른 연결·강제 종료)가 먼저 끝냈을 수 있어 잠근 뒤 다시 확인한다 —
    // 기록이 두 번 남지 않는 것은 이 재확인이 지킨다(running_records UNIQUE가 마지막 그물).
    // onGoal은 끝난 이유만 가른다(목표 도달 자동 종료 GOAL_REACHED) — 최종 상태는 확정 거리로만 정한다
    @Transactional
    public GoalCheck confirm(Long runningRoomId, UUID userIdValue, boolean onGoal, Optional<SealedRecord> sealed) {
        settle(runningRoomId, userIdValue, onGoal, sealed, null);
        return GoalCheck.reached();
    }

    // 탈퇴 정산(D-89) — 확정은 끝내기와 같고, 끝난 이유는 탈퇴 정산 · 쿨다운 없음이다.
    // 결과는 참가자 결과로 따로 보내지 않고 같은 트랜잭션의 정리 완료(14-6)에 싣는다(D-91) — 따로 쓰다 죽으면
    // 다시 온 요청이 '이미 정산함'으로 건너뛰어 그 결과가 메인에 가지 않는다.
    // 확정했으면 true, 그 사이 다른 종료가 먼저 끝냈으면 false다
    @Transactional
    public boolean confirmForAccountDeletion(Long runningRoomId, UUID userIdValue, UUID sagaId,
                                             Optional<SealedRecord> sealed) {
        return settle(runningRoomId, userIdValue, false, sealed, sagaId);
    }

    // sagaId가 있으면 탈퇴 정산이다
    private boolean settle(Long runningRoomId, UUID userIdValue, boolean onGoal, Optional<SealedRecord> sealed,
                           UUID sagaId) {
        RunningRoomId roomId = new RunningRoomId(runningRoomId);
        UserId userId = new UserId(userIdValue);
        // 같은 방의 끝내기가 한 줄로 서야 마지막 사람이 앞사람의 확정을 보고 방을 닫는다
        RunningRoom room = lockRunningRoomPort.lockById(roomId)
                .orElseThrow(RunningSessionUnavailableException::new);
        RoomPlayer player = room.playerOf(userId).orElseThrow(NotRoomPlayerException::new);
        if (!player.isActive()) {
            deleteTrackAfterCommit(runningRoomId, userId);
            return false;
        }
        if (player.getStatus() != RunningPlayerStatus.RUNNING) {
            throw new RunningNotStartableException();
        }
        // 3. 기록은 만들 수 있을 때만 남긴다 — 상태 확정과 기록 생성은 별개다
        LocalDateTime finishedAt = LocalDateTime.now();
        Optional<FinalizedRecord> finalized = sealed.map(record -> createRecord(runningRoomId, userIdValue, record))
                .map(created -> new FinalizedRecord(created.record(), created.ids(), finishedAt));
        // 4. 상태를 확정한다 — 확정 거리로만 판정한다
        int confirmedMeters = sealed.map(record -> record.analysis().totalDistanceMeters()).orElse(0);
        if (sagaId == null) {
            room.finish(userId, confirmedMeters, onGoal, runningFinishProperties.penaltyDistanceRatio(), finishedAt);
        } else {
            room.finishForAccountDeletion(userId, confirmedMeters, runningFinishProperties.penaltyDistanceRatio(),
                    finishedAt);
        }
        // 5. 방은 마지막 러너가 끝낼 때 닫힌다 — 방금 끝낸 자신은 이미 RUNNING이 아니다.
        //    강제 종료가 먼저 닫았으면 그 사람도 끝나 있어 여기까지 오지 않는다.
        //    한 번도 시작하지 않은 참가자(JOINED)는 여기서 끝내지 않는다 — 커밋 뒤 강제 종료와 같은 정리가 끝낸다
        if (!room.hasRunningPlayer()) {
            // 같은 트랜잭션에서 방금 만든 기록도 조회 앞의 자동 flush로 함께 보인다
            boolean hasRecord = existsRunningRecordPort.existsInRoom(roomId);
            room.close(hasRecord, finishedAt);
            // 콤보는 방 닫힘이 커밋된 뒤 별도 트랜잭션으로 남긴다 — 실패해도 이 종료는 지킨다.
            // 기록 없이 닫힌 방(CANCELLED)은 남길 것이 없어 상태만 지우고 방 콤보 이벤트도 보내지 않는다(D-121)
            if (hasRecord) {
                runningComboArchiver.archiveAfterCommit(runningRoomId);
            } else {
                runningComboArchiver.discardAfterCommit(runningRoomId);
            }
            // 한 번도 시작하지 않은 참가가 남았다 — 강제 종료 시각까지 두면 그동안 다음 러닝이 막힌다.
            // 커밋 뒤 강제 종료와 같은 정리로 노쇼를 끝낸다(메인 RunningForceFinishListener와 같다)
            if (room.hasNoShow()) {
                eventPublisher.publishEvent(new RunningForceFinishRequestedEvent(runningRoomId));
            }
        } else {
            // 남은 참가자와의 콤보를 끊는다 — 안 끊으면 방이 닫힐 때까지 남는다
            markComboFinishedAfterCommit(runningRoomId, userId);
        }
        RoomPlayer finished = room.playerOf(userId).orElseThrow();
        finishRunningPlayerPort.finish(room, finished);
        // 메인에 결과를 보낸다 — 같은 트랜잭션의 아웃박스라 확정이 롤백되면 결과도 나가지 않는다.
        // 방 상태는 방금 닫혔으면 끝 상태, 아니면 진행 중이다
        ParticipantResult result = new ParticipantResult(room, finished, finalized);
        if (sagaId == null) {
            publishParticipantResultPort.publish(result);
        } else {
            publishAccountCleanupCompletedPort.publish(sagaId, userIdValue, Optional.of(result));
        }
        deleteTrackAfterCommit(runningRoomId, userId);
        // 6. 상대 화면에 종료를 알린다 — 이후로는 끊김·늦은 좌표가 와도 FINISHED 그대로다
        finishLiveStatusAfterCommit(runningRoomId, userId, room.getTargetDistance().map(Distance::meters).orElse(null));
        return true;
    }

    // 솔로 방은 목표 거리가 없다 — 상한을 넘겨 실측 트랙을 자르지 않고 그대로 분석한다
    private int analysisTargetMeters(RunningRoom room) {
        return room.getTargetDistance().map(Distance::meters).orElse(UNLIMITED_TARGET_METERS);
    }

    // S3 원본·날씨는 봉인이 잠금 밖에서 끝냈다 — 여기서는 저장만 한다
    private CreatedRecord createRecord(Long runningRoomId, UUID userId, SealedRecord sealed) {
        TrackAnalysis analysis = sealed.analysis();
        RunningRecord record = RunningRecord.finish()
                .runningRoomId(runningRoomId)
                .userId(userId)
                .avgPace(analysis.avgPaceSecondsPerKm())
                .totalDistance(analysis.totalDistanceMeters())
                .totalDuration(analysis.totalDurationSeconds())
                // 구간 칼로리의 합이 아니라 확정 거리·시간으로 다시 낸다
                .totalCalories(CalorieCalculator.kcal(
                        analysis.avgPaceSecondsPerKm(), analysis.totalDurationSeconds(), sealed.weightKg()))
                .gpsTrackKey(sealed.gpsTrackKey())
                .segments(analysis.segments())
                .startAt(analysis.startAt())
                .endAt(analysis.endAt())
                .weatherCode(sealed.weather().code())
                .temperature(sealed.weather().temperature())
                .avgCadence(avgCadence(analysis.splits()))
                .totalElevationGain(analysis.totalElevationGainMeters())
                .splits(analysis.splits())
                .build();
        return new CreatedRecord(record, createRunningRecordPort.create(record));
    }

    private record CreatedRecord(RunningRecord record, CreatedRunningRecord ids) {
    }

    // 러닝 전체 평균이라 구간 시간으로 가중한다 — 산술 평균은 오래 걸린 구간을 과소평가한다.
    // 케이던스는 선택 항목이라 표본이 하나도 없으면 null로 남긴다
    private Integer avgCadence(List<SplitDraft> splits) {
        long weighted = 0;
        long seconds = 0;
        for (SplitDraft split : splits) {
            if (split.avgCadence() == null) {
                continue;
            }
            weighted += (long) split.avgCadence() * split.duration();
            seconds += split.duration();
        }
        return seconds == 0 ? null : (int) (weighted / seconds);
    }

    // 커밋이 실패하면 재시도가 같은 트랙으로 다시 확정해야 한다 — 삭제는 커밋 뒤로 미룬다.
    // 동기화가 없으면(트랜잭션 없이 페이크로 조립하는 테스트) 바로 지운다
    private void deleteTrackAfterCommit(Long runningRoomId, UserId userId) {
        afterCommit(() -> deleteRunningTrackPort.delete(runningRoomId, userId));
    }

    // 롤백된 종료를 FINISHED로 알리면 되돌릴 길이 없다 — 커밋 뒤에 알린다.
    // afterCommit은 확정이 돌아가기 전에 끝나므로 ack(RUNNING_FINISHED)보다 먼저다 —
    // ack를 받고 클라가 닫는 연결은 FINISHED를 덮지 못한다(I3)
    private void finishLiveStatusAfterCommit(Long runningRoomId, UserId userId, Integer targetDistanceMeters) {
        afterCommit(() -> liveRunningStatusChanger.change(runningRoomId, userId, targetDistanceMeters,
                LiveRunningStatus.FINISHED));
    }

    // 끝낸 사람은 상대의 다음 판정에서 끊기고, 늦은 좌표가 와도 다시 붙지 않는다
    private void markComboFinishedAfterCommit(Long runningRoomId, UserId userId) {
        afterCommit(() -> {
            try {
                markRunningComboFinishedPort.markFinished(runningRoomId, userId);
            } catch (RuntimeException e) {
                // 콤보는 곁가지다 — 종료를 실패로 만들지 않는다
                log.error("[러닝] 종료 참가자 콤보 끊기 실패: 처리하지 못한 예외 - roomId={}, userId={}",
                        runningRoomId, userId.value(), e);
            }
        });
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
            return;
        }
        action.run();
    }

    // 10m 경계로 자르기 전의 거리로 잰다 — 자른 값으로 재면 남은 거리가 최대 10m 부풀려진다.
    // 목표에 닿았으면 0이다. 목표 없는 솔로 방도 0이라 바로 확정된다
    private int remainingToGoal(Long runningRoomId, UUID userId, RunningRoom room,
                                FilteredTrack filtered, boolean onGoal, Long lastPointLagSec) {
        int target = room.getTargetDistance().map(Distance::meters).orElse(0);
        double remaining = target - filtered.totalMeters();
        if (remaining <= 0) {
            return 0;
        }
        // 화면은 목표 도달인데 서버가 미루는 원인이 일시정지인지 가른다 — 클라 로컬 거리가 경계 칸을 더했을 수 있다
        log.info("[러닝] 종료 건너뜀: 확정 거리 목표 미달 - roomId={}, userId={}, trigger={}, "
                        + "confirmedDistanceM={}, targetDistanceM={}, lastPointLagSec={}, "
                        + "pauseBoundaryCount={}, pauseRemovedDistanceM={}",
                runningRoomId, userId, onGoal ? "GOAL" : "FINISH",
                Math.round(filtered.totalMeters()), target, lastPointLagSec,
                filtered.summary().pauseBoundaryCount(),
                Math.round(filtered.summary().pauseRemovedMeters()));
        // 0.3m만 모자라도 1m로 알린다 — 0으로 알리면 클라가 끝난 줄 안다
        return (int) Math.ceil(remaining);
    }

    // 판정값을 실제 트랙으로 조정하려고 남긴다 — 원본 좌표는 남기지 않고, 들여다볼 러닝은
    // roomId·userId로 원본 트랙을 찾는다. 위치 메시지 경로라 MDC에 userId가 없어 직접 싣는다
    private void logFilter(Long runningRoomId, UUID userId, boolean onGoal, Long lastPointLagSec,
                           TrackFilterSummary summary) {
        log.info("[러닝] 트랙 필터 성공 - roomId={}, userId={}, trigger={}, lastPointLagSec={}, "
                        + "rawDistanceM={}, filteredDistanceM={}, pauseBoundaryCount={}, "
                        + "pauseRemovedDistanceM={}, accuracyDroppedCount={}, "
                        + "accuracyRemovedDistanceM={}, spikePointCount={}, "
                        + "jumpEdgeCount={}, spikeRemovedDistanceM={}, "
                        + "gapEdgeCount={}, gapAcceptedCount={}, gapRejectedCount={}, "
                        + "gapRejectedDistanceM={}, maxGapEdgeM={}, maxGapEdgeSec={}, stopCount={}, "
                        + "stopSec={}, stopRemovedDistanceM={}, maxStopSec={}, "
                        + "maxStopDisplacementM={}, radiusClampedCount={}",
                runningRoomId, userId, onGoal ? "GOAL" : "FINISH", lastPointLagSec,
                Math.round(summary.rawMeters()), Math.round(summary.filteredMeters()),
                summary.pauseBoundaryCount(), Math.round(summary.pauseRemovedMeters()),
                summary.accuracyDroppedCount(), Math.round(summary.accuracyRemovedMeters()),
                summary.spikePointCount(),
                summary.jumpEdgeCount(), Math.round(summary.spikeRemovedMeters()),
                summary.gapEdgeCount(), summary.gapAcceptedCount(), summary.gapRejectedCount(),
                Math.round(summary.gapRejectedMeters()), Math.round(summary.maxGapEdgeMeters()),
                Math.round(summary.maxGapEdgeSeconds()), summary.stopCount(),
                Math.round(summary.stopSeconds()), Math.round(summary.stopRemovedMeters()),
                Math.round(summary.maxStopSeconds()), Math.round(summary.maxStopDisplacementMeters()),
                summary.radiusClampedCount());
    }

    // 마지막으로 받은 좌표의 측정 시각이 지금보다 얼마나 앞서는지. 클라가 종료 전에 남은 좌표를 먼저 보냈으면
    // 1~2초, 안 보냈으면 배치 주기(10초)에 가깝다. 측정 시각은 단말 시계라 시계가 어긋난 단말은 값이 틀어진다
    private static Long lastPointLagSeconds(RunningTrack track) {
        if (track.isEmpty()) {
            return null;
        }
        LocalDateTime lastRecordedAt = track.points().get(track.points().size() - 1).recordedAt();
        return Duration.between(lastRecordedAt, LocalDateTime.now()).toSeconds();
    }
}
