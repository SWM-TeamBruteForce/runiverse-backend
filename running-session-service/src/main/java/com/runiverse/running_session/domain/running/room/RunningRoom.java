package com.runiverse.running_session.domain.running.room;

import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.metric.vo.Distance;
import com.runiverse.running_session.domain.running.player.vo.PlayerProfile;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.player.vo.Weight;
import com.runiverse.running_session.domain.running.room.exception.DuplicateRoomPlayerException;
import com.runiverse.running_session.domain.running.room.exception.InvalidCloseAtException;
import com.runiverse.running_session.domain.running.room.exception.InvalidRoomScheduleException;
import com.runiverse.running_session.domain.running.room.exception.InvalidRoomStatusTransitionException;
import com.runiverse.running_session.domain.running.room.exception.NotRoomPlayerException;
import com.runiverse.running_session.domain.running.room.exception.RoomPlayersRequiredException;
import com.runiverse.running_session.domain.running.room.exception.RunningRoomTypeRequiredException;
import com.runiverse.running_session.domain.running.room.exception.StartAtRequiredException;
import com.runiverse.running_session.domain.running.room.vo.Cooldowns;
import com.runiverse.running_session.domain.running.room.vo.PlayerCount;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import lombok.Builder;
import lombok.Getter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

// 확정 뒤 방 — 방 확정(14-1)으로만 태어난다. 메인 RunningRoom의 모집 규칙(합류 · 초대 · 평균 페이스)은 없고,
// 참가자를 자식으로 갖는다. 태어나기 · 프로필 사본 바꾸기 · 시작 · 끝내기 · 방 닫기를 한다 — 이탈은 M3에서 더한다
@Getter
public class RunningRoom {

    // 방 확정이 싣는 참가자 한 명
    public record ConfirmedPlayer(Long runningPlayerId, UUID userId, String nickname, String profileImageKey,
                                  BigDecimal weightKg) {
    }

    // 저장된 참가 행 — 되살릴 때 쓴다
    public record PlayerDraft(Long runningPlayerId, UUID userId, RunningPlayerStatus status,
                              String nickname, String profileImageKey, BigDecimal weightKg,
                              RunningPlayerEndReason endReason, LocalDateTime cooldownUntil,
                              LocalDateTime deletedAt) {
    }

    // 시작 뒤 혼자 남은 방에서 그만두는 것은 제재하지 않는다 — 메인 끝내기와 같은 기준
    private static final int PENALTY_MIN_PLAYER_COUNT = 2;

    private final RunningRoomId runningRoomId;        // 메인 번호 그대로 — 저장 전에도 있다
    private final RunningRoomType type;
    private RunningRoomStatus status;
    private final LocalDateTime startAt;
    private final LocalDateTime matchingClosedAt;     // 솔로는 null
    private final LocalDateTime forceFinishAt;        // 솔로는 null
    private LocalDateTime closeAt;                    // 닫힌 시각 — 열려 있는 동안 null
    private final Distance targetDistance;            // 목표 없는 솔로는 null
    private PlayerCount playerCount;
    private final Cooldowns cooldowns;
    private final List<RoomPlayer> players;

    @Builder
    private RunningRoom(Long runningRoomId, RunningRoomType type, RunningRoomStatus status,
                        LocalDateTime startAt, LocalDateTime matchingClosedAt, LocalDateTime forceFinishAt,
                        LocalDateTime closeAt, Integer targetDistance,
                        int currentPlayerCount, int maxPlayerCount,
                        int leaveCooldownSeconds, int earlyFinishCooldownSeconds,
                        List<PlayerDraft> players) {
        this.runningRoomId = new RunningRoomId(runningRoomId);
        if (type == null) {
            throw new RunningRoomTypeRequiredException();
        }
        this.type = type;
        this.status = status == null ? RunningRoomStatus.MATCHED : status;
        if (startAt == null) {
            throw new StartAtRequiredException();
        }
        this.startAt = startAt;
        validateSchedule(type, startAt, matchingClosedAt, forceFinishAt);
        this.matchingClosedAt = matchingClosedAt;
        this.forceFinishAt = forceFinishAt;
        validateCloseAt(this.status, closeAt);
        this.closeAt = closeAt;
        this.targetDistance = targetDistance == null ? null : new Distance(targetDistance);
        this.playerCount = new PlayerCount(currentPlayerCount, maxPlayerCount);
        this.cooldowns = new Cooldowns(leaveCooldownSeconds, earlyFinishCooldownSeconds);
        // 참가자는 방을 거쳐야만 만들어진다 — 밖에서는 PlayerDraft까지만 채울 수 있다
        this.players = new ArrayList<>();
        if (players != null) {
            players.forEach(draft -> this.players.add(RoomPlayer.restore(draft)));
        }
        validateUniquePlayers(this.players);
    }

    // 방 확정 — 확정 순간 방에 남은 사람만 JOINED로 들어오고, 인원은 그 수다(14-1)
    public static RunningRoom confirm(Long runningRoomId, RunningRoomType type, LocalDateTime startAt,
                                      LocalDateTime matchingClosedAt, LocalDateTime forceFinishAt,
                                      Integer targetDistance, int maxPlayerCount, Cooldowns cooldowns,
                                      List<ConfirmedPlayer> players) {
        if (players == null || players.isEmpty()) {
            throw new RoomPlayersRequiredException();
        }
        RunningRoom room = builder()
                .runningRoomId(runningRoomId)
                .type(type)
                .startAt(startAt)
                .matchingClosedAt(matchingClosedAt)
                .forceFinishAt(forceFinishAt)
                .targetDistance(targetDistance)
                .currentPlayerCount(players.size())   // 정원을 넘으면 PlayerCount가 막는다
                .maxPlayerCount(maxPlayerCount)
                .leaveCooldownSeconds(cooldowns.leaveSeconds())
                .earlyFinishCooldownSeconds(cooldowns.earlyFinishSeconds())
                .build();
        players.forEach(player -> room.players.add(RoomPlayer.joined(
                new RunningPlayerId(player.runningPlayerId()), new UserId(player.userId()),
                new PlayerProfile(player.nickname(), player.profileImageKey()), new Weight(player.weightKg()))));
        validateUniquePlayers(room.players);
        return room;
    }

    // 사용자 변경(14-2) — 진행 중인 참가자의 프로필 사본만 바꾼다. 끝난 참가는 사본이 비어 있어 바꿀 것이 없다
    public RoomPlayer changePlayerProfile(UserId userId, PlayerProfile profile) {
        RoomPlayer player = activePlayerOf(userId).orElseThrow(NotRoomPlayerException::new);
        player.changeProfile(profile);
        return player;
    }

    // 시작(RUNNING_START) — 방은 처음 한 번만 STARTED가 되고, 참가자는 각자 RUNNING이 된다
    // (시작 시각에 앱을 켜지 않은 사람까지 RUNNING이 되면 안 된다). 다시 붙기는 둘 다 이미 시작이라 바뀌지 않는다.
    // 시작 시각 · 끝난 방 · 끝난 참가는 핸들러가 먼저 오류 코드로 거른다 — 여기서 터지면 그 검사가 샌 것이다
    public RoomPlayer start(UserId userId) {
        RoomPlayer player = activePlayerOf(userId).orElseThrow(NotRoomPlayerException::new);
        if (status != RunningRoomStatus.STARTED) {
            this.status = status.transitionTo(RunningRoomStatus.STARTED);
        }
        player.start();
        return player;
    }

    // 시작 예약(RUNNING_START) — 시작 시각에 아무도 시작 메시지를 보내지 않은 방을 STARTED로 올린다.
    // 참가자는 올리지 않는다 — 각자 RUNNING_START를 보낸 사람만 RUNNING이다. MATCHED가 아니면 핸들러가 먼저 거른다
    public void startOnSchedule() {
        this.status = status.transitionTo(RunningRoomStatus.STARTED);
    }

    // 아직 끝나지 않은 참가가 하나라도 있는가 — 받을 사람이 없는 방에는 시작 통지를 보내지 않는다
    public boolean hasActivePlayer() {
        return players.stream().anyMatch(RoomPlayer::isActive);
    }

    // 끝내기 — 확정 거리로만 완주 · 이탈을 가른다. 어느 길로 끝났는지(RUNNING_FINISH의 forced, 자동 종료)는
    // 최종 상태를 정하지 않고 끝난 이유만 가른다. 인원은 줄이지 않는다 — 시작 뒤 인원은 미출석자의 이탈로만 준다.
    // RUNNING이 아닌 참가는 핸들러가 먼저 거른다 — 여기서 터지면 그 검사가 샌 것이다
    public RoomPlayer finish(UserId userId, int confirmedMeters, boolean onGoal, double penaltyDistanceRatio,
                             LocalDateTime finishedAt) {
        RoomPlayer player = activePlayerOf(userId).orElseThrow(NotRoomPlayerException::new);
        if (reachedGoal(confirmedMeters)) {
            player.complete(onGoal ? RunningPlayerEndReason.GOAL_REACHED : RunningPlayerEndReason.COMPLETED,
                    finishedAt);
            return player;
        }
        boolean penalty = earlyFinishPenalty(confirmedMeters, penaltyDistanceRatio);
        player.leaveRunning(penalty ? finishedAt.plusSeconds(cooldowns.earlyFinishSeconds()) : null, finishedAt);
        return player;
    }

    // 탈퇴 정산(D-89) — 뛰던 참가를 끝내기와 같은 판정으로 끝낸다. 끝난 이유는 탈퇴 정산이고 쿨다운은 걸지 않는다.
    // RUNNING이 아닌 참가는 핸들러가 먼저 거른다
    public RoomPlayer finishForAccountDeletion(UserId userId, int confirmedMeters, double penaltyDistanceRatio,
                                               LocalDateTime finishedAt) {
        RoomPlayer player = activePlayerOf(userId).orElseThrow(NotRoomPlayerException::new);
        boolean completed = reachedGoal(confirmedMeters);
        player.finishForAccountDeletion(completed,
                !completed && earlyFinishPenalty(confirmedMeters, penaltyDistanceRatio), finishedAt);
        return player;
    }

    // 목표가 없는 솔로 러닝은 사용자가 끝낸 것이 곧 완주다 — 비율을 잴 기준이 없다
    private boolean reachedGoal(int confirmedMeters) {
        return targetDistance == null || confirmedMeters >= targetDistance.meters();
    }

    // 제재는 매칭 방에만 있다 — 친구끼리인 초대 방은 약속 장치가 필요 없다.
    // 혼자 남은 방에서 그만두는 것도 제재하지 않는다 — 곤란해지는 상대가 없다(메인과 같은 기준)
    private boolean earlyFinishPenalty(int confirmedMeters, double penaltyDistanceRatio) {
        double ratio = (double) confirmedMeters / targetDistance.meters();
        return type == RunningRoomType.MATCH
                && ratio < penaltyDistanceRatio
                && playerCount.current() >= PENALTY_MIN_PLAYER_COUNT;
    }

    // 확정 뒤 이탈(RUNNING_LEAVE) — 시작하지 않은 참가가 나가고 인원이 하나 준다. 0명이 되면 방을 취소로 닫는다.
    // 방이 시작됐어도 본인이 JOINED면 나갈 수 있다 — 인원이 줄어야 혼자 남은 사람이 이어서 나갈 때 면제된다(메인과 같다).
    // 제재는 매칭 방이고 나가기 전 인원이 둘 이상일 때만이다 — 확정 뒤라 모집 마감 조건은 늘 참이다.
    // 닫힌 방 · 뛰는 사람은 핸들러가 먼저 거른다 — 여기서 터지면 그 검사가 샌 것이다
    public RoomPlayer leave(UserId userId, LocalDateTime leftAt) {
        return leaveJoined(userId, leftAt, (player, penalty) ->
                player.leaveAfterConfirm(penalty ? leftAt.plusSeconds(cooldowns.leaveSeconds()) : null, leftAt));
    }

    // 탈퇴 정산(D-89) — 시작하지 않은 참가가 나간다. 판정은 확정 뒤 이탈과 같고 끝난 이유만 다르다.
    // 쿨다운은 걸지 않는다 — 곧 지워질 사용자라 막을 다음 신청이 없다. 제재 여부는 최종 상태에만 남긴다
    public RoomPlayer leaveForAccountDeletion(UserId userId, LocalDateTime leftAt) {
        return leaveJoined(userId, leftAt, (player, penalty) -> player.leaveForAccountDeletion(penalty, leftAt));
    }

    private RoomPlayer leaveJoined(UserId userId, LocalDateTime leftAt, BiConsumer<RoomPlayer, Boolean> end) {
        RoomPlayer player = activePlayerOf(userId).orElseThrow(NotRoomPlayerException::new);
        if (status.isTerminal()) {
            throw new InvalidRoomStatusTransitionException();
        }
        // 바꾸기 전에 모두 계산한다 — 참가자 전이가 터지면 방은 그대로다
        PlayerCount left = playerCount.leave();
        boolean lastOne = left.current() == 0;
        RunningRoomStatus next = lastOne ? status.transitionTo(RunningRoomStatus.CANCELLED) : status;
        boolean penalty = type == RunningRoomType.MATCH && playerCount.current() >= PENALTY_MIN_PLAYER_COUNT;
        end.accept(player, penalty);
        this.playerCount = left;
        this.status = next;
        if (lastOne) {
            this.closeAt = leftAt;
        }
        return player;
    }

    // 강제 종료 — 한 번도 시작하지 않은 참가(JOINED)를 모두 노쇼로 끝내고 돌려준다. 인원은 줄이지 않는다.
    // 페널티 여부는 순회 전에 굳힌다 — 처리하면서 세면 순서에 따라 뒤쪽만 면제받는다.
    // 매칭 방이고 확정 인원이 둘 이상일 때만 제재한다 — 혼자였으면 곤란해지는 상대가 없다(메인과 같은 기준)
    public List<RoomPlayer> leaveNoShows(LocalDateTime leftAt) {
        boolean penalty = type == RunningRoomType.MATCH && playerCount.current() >= PENALTY_MIN_PLAYER_COUNT;
        LocalDateTime cooldownUntil = penalty ? leftAt.plusSeconds(cooldowns.leaveSeconds()) : null;
        List<RoomPlayer> noShows = players.stream()
                .filter(player -> player.isActive() && player.getStatus() == RunningPlayerStatus.JOINED)
                .toList();
        noShows.forEach(player -> player.leaveWithoutShowing(cooldownUntil, leftAt));
        return noShows;
    }

    // 아직 달리고 있는 참가자 — 강제 종료가 워커로 하나씩 끝낸다
    public List<UserId> runners() {
        return players.stream()
                .filter(player -> player.getStatus() == RunningPlayerStatus.RUNNING)
                .map(RoomPlayer::getUserId)
                .toList();
    }

    // 한 번도 시작하지 않은 참가가 남았나 — 방이 닫힌 뒤에도 남으면 다음 러닝을 막는다
    public boolean hasNoShow() {
        return players.stream()
                .anyMatch(player -> player.isActive() && player.getStatus() == RunningPlayerStatus.JOINED);
    }

    // 아직 달리는 참가자가 있나 — 마지막 러너가 끝낼 때 방을 닫는다
    public boolean hasRunningPlayer() {
        return players.stream().anyMatch(player -> player.getStatus() == RunningPlayerStatus.RUNNING);
    }

    // 방 닫기 — 유효 기록이 하나라도 있으면 FINISHED, 없으면 CANCELLED다.
    // 시작만 눌렀거나 몇십 미터 만에 그만둔 방을 완료로 남기지 않는다
    public void close(boolean hasRecord, LocalDateTime closedAt) {
        this.status = status.transitionTo(hasRecord ? RunningRoomStatus.FINISHED : RunningRoomStatus.CANCELLED);
        this.closeAt = closedAt;
    }

    // 끝난 참가까지 찾는다 — 끝내기는 이미 끝난 참가자에게도 ack를 다시 보내야 멱등이다
    public Optional<RoomPlayer> playerOf(UserId userId) {
        return players.stream().filter(player -> player.isSameUser(userId)).findFirst();
    }

    // 방에 남아 있는 참가 — 끝난 참가는 아니다
    public Optional<RoomPlayer> activePlayerOf(UserId userId) {
        return players.stream()
                .filter(player -> player.isActive() && player.isSameUser(userId))
                .findFirst();
    }

    public List<RoomPlayer> getPlayers() {
        return Collections.unmodifiableList(players);
    }

    public Optional<LocalDateTime> getMatchingClosedAt() {
        return Optional.ofNullable(matchingClosedAt);
    }

    public Optional<LocalDateTime> getForceFinishAt() {
        return Optional.ofNullable(forceFinishAt);
    }

    public Optional<LocalDateTime> getCloseAt() {
        return Optional.ofNullable(closeAt);
    }

    public Optional<Distance> getTargetDistance() {
        return Optional.ofNullable(targetDistance);
    }

    // 솔로는 모집 · 강제 종료가 없다. 매칭 · 초대는 마감 < 시작 < 강제 종료 순서다
    private static void validateSchedule(RunningRoomType type, LocalDateTime startAt,
                                         LocalDateTime matchingClosedAt, LocalDateTime forceFinishAt) {
        boolean valid = type == RunningRoomType.SOLO
                ? matchingClosedAt == null && forceFinishAt == null
                : matchingClosedAt != null && forceFinishAt != null
                && matchingClosedAt.isBefore(startAt) && forceFinishAt.isAfter(startAt);
        if (!valid) {
            throw new InvalidRoomScheduleException();
        }
    }

    // 닫힌 시각은 종료 상태와 짝이다 — DB에서 복원할 때 어긋난 행을 여기서 잡는다
    private static void validateCloseAt(RunningRoomStatus status, LocalDateTime closeAt) {
        if (status.isTerminal() != (closeAt != null)) {
            throw new InvalidCloseAtException();
        }
    }

    // 한 방에 같은 사용자 · 같은 참가 번호가 둘이면 메인 계약이 깨진 것이다
    private static void validateUniquePlayers(List<RoomPlayer> players) {
        Set<UserId> users = new HashSet<>();
        Set<RunningPlayerId> ids = new HashSet<>();
        for (RoomPlayer player : players) {
            if (!users.add(player.getUserId()) || !ids.add(player.getRunningPlayerId())) {
                throw new DuplicateRoomPlayerException();
            }
        }
    }
}
