package com.runiverse.running_session.domain.running.room;

import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.exception.InvalidPlayerProfileException;
import com.runiverse.running_session.domain.running.player.exception.InvalidPlayerStatusTransitionException;
import com.runiverse.running_session.domain.running.player.vo.PlayerProfile;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.player.vo.Weight;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.Optional;

// 방 안의 참가자 — 방 애그리거트의 자식이라 방을 거쳐서만 만들고 바꾼다.
// 메인은 신청(RunningPlayer)과 방 배정(RoomSession)이 따로지만, 세션은 확정 뒤라 모집 칼럼이 없고
// 이탈 · 끝내기가 방 인원과 함께 바뀌어 방 안에 둔다
@Getter
public class RoomPlayer {

    private final RunningPlayerId runningPlayerId;   // 메인 번호 그대로
    private final UserId userId;
    private RunningPlayerStatus status;
    private PlayerProfile profile;                   // 진행 중일 때만 있다(D-97)
    private Weight weight;                           // 진행 중일 때만 있다
    private RunningPlayerEndReason endReason;        // 끝났을 때만 있다
    private LocalDateTime cooldownUntil;             // 페널티가 있을 때만 — 끝난 뒤에도 남는다
    private LocalDateTime deletedAt;                 // 참가가 끝난 시각

    private RoomPlayer(RunningPlayerId runningPlayerId, UserId userId, RunningPlayerStatus status,
                       PlayerProfile profile, Weight weight, RunningPlayerEndReason endReason,
                       LocalDateTime cooldownUntil, LocalDateTime deletedAt) {
        boolean ended = deletedAt != null;
        // 러닝 DB CHECK와 같은 짝 — 끝난 참가는 끝난 이유가 있고, 프로필 · 몸무게가 남지 않는다
        if (ended != (endReason != null)) {
            throw new InvalidPlayerStatusTransitionException();
        }
        if (ended ? (profile != null || weight != null) : (profile == null || weight == null)) {
            throw new InvalidPlayerProfileException();
        }
        this.runningPlayerId = runningPlayerId;
        this.userId = userId;
        this.status = status;
        this.profile = profile;
        this.weight = weight;
        this.endReason = endReason;
        this.cooldownUntil = cooldownUntil;
        this.deletedAt = deletedAt;
    }

    // 확정 순간 방에 남은 사람 — 아직 달리지 않은 JOINED로 들어온다
    static RoomPlayer joined(RunningPlayerId runningPlayerId, UserId userId, PlayerProfile profile, Weight weight) {
        return new RoomPlayer(runningPlayerId, userId, RunningPlayerStatus.JOINED, profile, weight,
                null, null, null);
    }

    // 저장된 행에서 되살린다
    static RoomPlayer restore(RunningRoom.PlayerDraft draft) {
        PlayerProfile profile = draft.nickname() == null ? null
                : new PlayerProfile(draft.nickname(), draft.profileImageKey());
        Weight weight = draft.weightKg() == null ? null : new Weight(draft.weightKg());
        return new RoomPlayer(new RunningPlayerId(draft.runningPlayerId()), new UserId(draft.userId()),
                draft.status(), profile, weight, draft.endReason(), draft.cooldownUntil(), draft.deletedAt());
    }

    // 사용자 변경(14-2) — 몸무게는 확정 때 값 그대로다(확정 뒤 바꾼 몸무게는 이 러닝에 들어가지 않는다)
    void changeProfile(PlayerProfile profile) {
        this.profile = profile;
    }

    // 시작(RUNNING_START) — 처음이면 JOINED → RUNNING. 이미 RUNNING이면 다시 붙기라 그대로다.
    // 끝난 참가(이탈 · 완주)는 상태 전이가 막는다 — 핸들러가 먼저 걸러야 하므로 여기서 터지면 버그다
    void start() {
        if (status == RunningPlayerStatus.RUNNING) {
            return;
        }
        this.status = status.transitionTo(RunningPlayerStatus.RUNNING);
    }

    // 끝내기 — 목표를 채웠거나 목표 없는 솔로다. 끝난 참가는 프로필 · 몸무게를 남기지 않는다(D-97)
    void complete(RunningPlayerEndReason endReason, LocalDateTime finishedAt) {
        end(RunningPlayerStatus.COMPLETED, endReason, null, finishedAt);
    }

    // 끝내기 — 목표에 못 미쳐 끝냈다. 페널티면 쿨다운이 끝나는 절대 시각을 남긴다 — 결과를 다시 보내도 같은 값이다(D-103)
    void leaveRunning(LocalDateTime cooldownUntil, LocalDateTime finishedAt) {
        end(status.leaveWith(cooldownUntil != null), RunningPlayerEndReason.EARLY_FINISH, cooldownUntil, finishedAt);
    }

    // 강제 종료 — 시작 시각부터 강제 종료까지 한 번도 시작하지 않았다. 확정 뒤 이탈과 같게 다룬다(메인과 같다).
    // 페널티면 쿨다운이 끝나는 절대 시각을 남긴다
    void leaveWithoutShowing(LocalDateTime cooldownUntil, LocalDateTime leftAt) {
        end(status.leaveWith(cooldownUntil != null), RunningPlayerEndReason.NO_SHOW, cooldownUntil, leftAt);
    }

    // 확정 뒤 이탈 — 시작하지 않은 참가만 나간다. 뛰는 사람은 끝내기로 그만둔다 — 핸들러가 먼저 거른다.
    // 페널티면 쿨다운이 끝나는 절대 시각을 남긴다
    void leaveAfterConfirm(LocalDateTime cooldownUntil, LocalDateTime leftAt) {
        if (status != RunningPlayerStatus.JOINED) {
            throw new InvalidPlayerStatusTransitionException();
        }
        end(status.leaveWith(cooldownUntil != null), RunningPlayerEndReason.LEFT_AFTER_CONFIRM, cooldownUntil, leftAt);
    }

    // 탈퇴 정산(D-89) — 시작하지 않은 참가가 계정과 함께 나간다. 제재 여부는 최종 상태에만 남기고 쿨다운은 걸지 않는다 —
    // 곧 지워질 사용자라 막을 다음 신청이 없다. 뛰는 사람은 끝내기로 정산한다 — 핸들러가 먼저 거른다
    void leaveForAccountDeletion(boolean penalty, LocalDateTime leftAt) {
        if (status != RunningPlayerStatus.JOINED) {
            throw new InvalidPlayerStatusTransitionException();
        }
        end(status.leaveWith(penalty), RunningPlayerEndReason.ACCOUNT_DELETION, null, leftAt);
    }

    // 탈퇴 정산 — 뛰던 참가를 마지막 좌표까지로 끝낸다. 완주 · 이탈 판정은 끝내기와 같고 쿨다운은 걸지 않는다
    void finishForAccountDeletion(boolean completed, boolean penalty, LocalDateTime finishedAt) {
        RunningPlayerStatus next = completed ? RunningPlayerStatus.COMPLETED : status.leaveWith(penalty);
        end(next, RunningPlayerEndReason.ACCOUNT_DELETION, null, finishedAt);
    }

    private void end(RunningPlayerStatus next, RunningPlayerEndReason endReason, LocalDateTime cooldownUntil,
                     LocalDateTime finishedAt) {
        this.status = status.transitionTo(next);
        this.endReason = endReason;
        this.cooldownUntil = cooldownUntil;
        this.deletedAt = finishedAt;
        this.profile = null;
        this.weight = null;
    }

    public boolean isActive() {
        return deletedAt == null;
    }

    public boolean isSameUser(UserId userId) {
        return this.userId.equals(userId);
    }

    public Optional<PlayerProfile> getProfile() {
        return Optional.ofNullable(profile);
    }

    public Optional<Weight> getWeight() {
        return Optional.ofNullable(weight);
    }

    public Optional<RunningPlayerEndReason> getEndReason() {
        return Optional.ofNullable(endReason);
    }

    public Optional<LocalDateTime> getCooldownUntil() {
        return Optional.ofNullable(cooldownUntil);
    }

    public Optional<LocalDateTime> getDeletedAt() {
        return Optional.ofNullable(deletedAt);
    }
}
