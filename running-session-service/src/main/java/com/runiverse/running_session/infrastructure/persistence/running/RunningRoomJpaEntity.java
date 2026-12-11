package com.runiverse.running_session.infrastructure.persistence.running;

import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_session.infrastructure.persistence.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Check;

import java.time.LocalDateTime;

// 확정 뒤 방 — 방 확정(14-1)으로만 들어온다. 메인 running_rooms와 같은 모양에서 모집 칼럼(avg_pace)과
// 관리자 숨김(deleted_at)을 빼고, 확정이 싣는 시각 · 쿨다운 길이를 더했다(erd 7장)
@Getter
@Entity
@Table(name = "running_rooms")
@Check(name = "ck_running_room_type", constraints = "type in ('SOLO', 'MATCH', 'INVITE')")
@Check(name = "ck_running_room_status",
        constraints = "status in ('MATCHED', 'STARTED', 'FINISHED', 'CANCELLED')")
@Check(name = "ck_running_room_player_count",
        constraints = "max_player_count >= 1 and current_player_count >= 0"
                + " and current_player_count <= max_player_count")
@Check(name = "ck_running_room_target_distance",
        constraints = "target_distance between 1 and 500000")
@Check(name = "ck_running_room_close_at",
        constraints = "(status in ('FINISHED', 'CANCELLED') and close_at is not null)"
                + " or (status not in ('FINISHED', 'CANCELLED') and close_at is null)")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RunningRoomJpaEntity extends BaseTimeEntity {

    // 메인이 매긴 번호 그대로 — 세션은 방 번호를 새로 매기지 않는다(D-27)
    @Id
    @Column(name = "running_room_id", nullable = false, updatable = false)
    private Long runningRoomId;
    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, updatable = false, length = 10)
    private RunningRoomType type;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private RunningRoomStatus status;
    @Column(name = "start_at", nullable = false, updatable = false)
    private LocalDateTime startAt;
    // 모집 마감 시각 — 확정 뒤 이탈 페널티의 기준. 솔로는 null
    @Column(name = "matching_closed_at", updatable = false)
    private LocalDateTime matchingClosedAt;
    // 강제 종료 시각(start_at + 6시간). 솔로는 null
    @Column(name = "force_finish_at", updatable = false)
    private LocalDateTime forceFinishAt;
    // 방이 닫힌 시각 — FINISHED · CANCELLED 때 찍힌다. 열려 있는 동안은 null
    @Column(name = "close_at")
    private LocalDateTime closeAt;
    // 방 목표 거리(미터) — 목표 없는 솔로는 null
    @Column(name = "target_distance", updatable = false)
    private Integer targetDistance;
    @Column(name = "max_player_count", nullable = false, updatable = false)
    private int maxPlayerCount;
    // 확정 때 참가자 수, 확정 뒤 이탈마다 줄인다
    @Column(name = "current_player_count", nullable = false)
    private int currentPlayerCount;
    // 확정 뒤 이탈 · 노쇼 쿨다운 길이(초) — 메인 설정값을 확정이 실어 온다
    @Column(name = "leave_cooldown_seconds", nullable = false, updatable = false)
    private int leaveCooldownSeconds;
    // 조기 종료 쿨다운 길이(초)
    @Column(name = "early_finish_cooldown_seconds", nullable = false, updatable = false)
    private int earlyFinishCooldownSeconds;

    private RunningRoomJpaEntity(Long runningRoomId, RunningRoomType type, LocalDateTime startAt,
                                 LocalDateTime matchingClosedAt, LocalDateTime forceFinishAt,
                                 Integer targetDistance, int maxPlayerCount, int currentPlayerCount,
                                 int leaveCooldownSeconds, int earlyFinishCooldownSeconds) {
        this.runningRoomId = runningRoomId;
        this.type = type;
        this.status = RunningRoomStatus.MATCHED;
        this.startAt = startAt;
        this.matchingClosedAt = matchingClosedAt;
        this.forceFinishAt = forceFinishAt;
        this.targetDistance = targetDistance;
        this.maxPlayerCount = maxPlayerCount;
        this.currentPlayerCount = currentPlayerCount;
        this.leaveCooldownSeconds = leaveCooldownSeconds;
        this.earlyFinishCooldownSeconds = earlyFinishCooldownSeconds;
    }

    // 세션 방은 확정(MATCHED)된 채로만 태어난다
    public static RunningRoomJpaEntity confirmed(Long runningRoomId, RunningRoomType type, LocalDateTime startAt,
                                                 LocalDateTime matchingClosedAt, LocalDateTime forceFinishAt,
                                                 Integer targetDistance, int maxPlayerCount,
                                                 int currentPlayerCount, int leaveCooldownSeconds,
                                                 int earlyFinishCooldownSeconds) {
        return new RunningRoomJpaEntity(runningRoomId, type, startAt, matchingClosedAt, forceFinishAt,
                targetDistance, maxPlayerCount, currentPlayerCount,
                leaveCooldownSeconds, earlyFinishCooldownSeconds);
    }

    // 상태만 바꾼다 — 전이 규칙은 도메인이 지켰다
    public void changeStatus(RunningRoomStatus status) {
        this.status = status;
    }

    // 확정 뒤 이탈로 인원이 줄었다 — 범위는 도메인이 지켰다
    public void changeCurrentPlayerCount(int currentPlayerCount) {
        this.currentPlayerCount = currentPlayerCount;
    }

    // 방이 닫혔다 — 상태와 닫힌 시각은 짝이다(ck_running_room_close_at)
    public void close(RunningRoomStatus status, LocalDateTime closeAt) {
        this.status = status;
        this.closeAt = closeAt;
    }
}
