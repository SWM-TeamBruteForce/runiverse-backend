package com.runiverse.running_session.infrastructure.persistence.running;

import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.infrastructure.persistence.common.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Check;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

// 참가 — 방 확정(14-1)으로만 들어온다. 메인의 running_room_sessions가 하던 배정을 running_room_id 하나로 하고,
// 사용자 정보는 진행 중일 때만 이 행에 사본으로 둔다(D-97). 모집 칼럼(avg_pace · target_distance · start_at ·
// desired_player_count)은 없다(erd 7장)
@Getter
@Entity
@Table(
        name = "running_players",
        indexes = {
                // 방에 남은 사람 — running_room_id = ? and deleted_at is null
                @Index(name = "idx_running_player_room", columnList = "running_room_id, deleted_at"),
                // 사용자 변경(14-2) — user_id = ? and deleted_at is null인 행만 고친다
                @Index(name = "idx_running_player_user", columnList = "user_id, deleted_at")
        }
)
@Check(name = "ck_running_player_status",
        constraints = "status in ('JOINED', 'RUNNING', 'COMPLETED',"
                + " 'MATCHED_LEFT_PENALTY', 'MATCHED_LEFT_NO_PENALTY',"
                + " 'RUNNING_LEFT_PENALTY', 'RUNNING_LEFT_NO_PENALTY')")
@Check(name = "ck_running_player_end_reason",
        constraints = "end_reason is null or end_reason in ('COMPLETED', 'GOAL_REACHED', 'EARLY_FINISH',"
                + " 'FORCE_FINISHED', 'NO_SHOW', 'LEFT_AFTER_CONFIRM', 'ACCOUNT_DELETION')")
// 참가가 끝나면 프로필 · 몸무게가 남지 않는다 — cooldown_until은 끝난 뒤에도 남아 넣지 않는다(D-103)
@Check(name = "ck_running_player_profile_cleared",
        constraints = "deleted_at is null or (nickname is null and profile_image_key is null and weight_kg is null)")
// 끝난 참가는 끝난 이유가 있다
@Check(name = "ck_running_player_ended", constraints = "(deleted_at is null) = (end_reason is null)")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RunningPlayerJpaEntity extends BaseTimeEntity {

    // 메인이 매긴 참가 신청 번호 그대로(D-27)
    @Id
    @Column(name = "running_player_id", nullable = false, updatable = false)
    private Long runningPlayerId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "running_room_id", nullable = false, updatable = false,
            foreignKey = @ForeignKey(name = "fk_running_player_room"))
    private RunningRoomJpaEntity room;
    // 논리 참조 — 세션에 사용자 테이블이 없어 FK가 없다
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;
    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private RunningPlayerStatus status;
    // 끝날 때 세션이 적는다. 진행 중이면 null
    @Enumerated(EnumType.STRING)
    @Column(name = "end_reason", length = 30)
    private RunningPlayerEndReason endReason;
    // 프로필 사본 — 진행 중일 때만 있다(D-97)
    @Column(name = "nickname", length = 16)
    private String nickname;
    // 사진 S3 key(주소가 아니다 — 보낼 때 세션이 서명한다). 사진이 없으면 null
    @Column(name = "profile_image_key", length = 255)
    private String profileImageKey;
    // 확정 때 몸무게 — 칼로리용. 확정 뒤 바꾼 몸무게는 이 러닝에 들어가지 않는다
    @Column(name = "weight_kg", precision = 4, scale = 1)
    private BigDecimal weightKg;
    // 페널티 쿨다운이 끝나는 절대 시각 — 끝낼 때 세션이 계산해 적는다. 끝난 뒤에도 남는다
    @Column(name = "cooldown_until")
    private LocalDateTime cooldownUntil;
    // 삭제가 아니라 참가가 끝난 시각 — 비어 있으면 방에 남아 있다
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    private RunningPlayerJpaEntity(Long runningPlayerId, RunningRoomJpaEntity room, UUID userId,
                                   String nickname, String profileImageKey, BigDecimal weightKg) {
        this.runningPlayerId = runningPlayerId;
        this.room = room;
        this.userId = userId;
        this.status = RunningPlayerStatus.JOINED;
        this.nickname = nickname;
        this.profileImageKey = profileImageKey;
        this.weightKg = weightKg;
    }

    // 확정 순간 방에 남은 사람만 들어온다 — 아직 달리지 않은 JOINED로 태어난다
    public static RunningPlayerJpaEntity joined(Long runningPlayerId, RunningRoomJpaEntity room, UUID userId,
                                                String nickname, String profileImageKey, BigDecimal weightKg) {
        return new RunningPlayerJpaEntity(runningPlayerId, room, userId, nickname, profileImageKey, weightKg);
    }

    // 사용자 변경(14-2) — 진행 중 행의 프로필만 바꾼다. 몸무게는 확정 때 값 그대로다
    public void changeProfile(String nickname, String profileImageKey) {
        this.nickname = nickname;
        this.profileImageKey = profileImageKey;
    }

    // 상태만 바꾼다 — 전이 규칙은 도메인이 지켰다
    public void changeStatus(RunningPlayerStatus status) {
        this.status = status;
    }

    // 참가가 끝났다 — 끝난 이유 · 쿨다운 시각 · 끝난 시각을 남기고 사용자 사본을 지운다(D-97 · D-103).
    // 값은 도메인이 정했다 — CHECK(ck_running_player_ended · ck_running_player_profile_cleared)가 마지막 그물이다
    public void end(RunningPlayerStatus status, RunningPlayerEndReason endReason, LocalDateTime cooldownUntil,
                    LocalDateTime deletedAt) {
        this.status = status;
        this.endReason = endReason;
        this.cooldownUntil = cooldownUntil;
        this.deletedAt = deletedAt;
        this.nickname = null;
        this.profileImageKey = null;
        this.weightKg = null;
    }
}
