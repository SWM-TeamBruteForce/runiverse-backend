package com.runiverse.running_session.unit_test.running.domain.room;

import com.runiverse.running_session.domain.common.vo.UserId;
import com.runiverse.running_session.domain.running.player.exception.InvalidPlayerProfileException;
import com.runiverse.running_session.domain.running.player.exception.InvalidPlayerStatusTransitionException;
import com.runiverse.running_session.domain.running.player.vo.PlayerProfile;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerEndReason;
import com.runiverse.running_session.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_session.domain.running.room.RoomPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom.ConfirmedPlayer;
import com.runiverse.running_session.domain.running.room.RunningRoom.PlayerDraft;
import com.runiverse.running_session.domain.running.room.RunningRoom;
import com.runiverse.running_session.domain.running.room.exception.DuplicateRoomPlayerException;
import com.runiverse.running_session.domain.running.room.exception.InvalidCloseAtException;
import com.runiverse.running_session.domain.running.room.exception.InvalidPlayerCountException;
import com.runiverse.running_session.domain.running.room.exception.InvalidRoomScheduleException;
import com.runiverse.running_session.domain.running.room.exception.InvalidRoomStatusTransitionException;
import com.runiverse.running_session.domain.running.room.exception.NotRoomPlayerException;
import com.runiverse.running_session.domain.running.room.exception.RoomPlayersRequiredException;
import com.runiverse.running_session.domain.running.room.vo.Cooldowns;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_session.domain.running.room.vo.RunningRoomType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class RunningRoomTest {

    private static final LocalDateTime START_AT = LocalDateTime.of(2026, 12, 5, 19, 0);
    private static final Cooldowns COOLDOWNS = new Cooldowns(1200, 1200);
    private static final UUID USER_A = UUID.fromString("01a0f2d4-6180-7000-8000-446655440015");
    private static final UUID USER_B = UUID.fromString("01a0f2d4-6180-7000-8000-446655440016");

    private static ConfirmedPlayer player(long id, UUID userId) {
        return new ConfirmedPlayer(id, userId, "완두콩", "profiles/a.jpg", new BigDecimal("68.5"));
    }

    private static RunningRoom matchRoom(List<ConfirmedPlayer> players) {
        return RunningRoom.confirm(125L, RunningRoomType.MATCH, START_AT, START_AT.minusMinutes(10),
                START_AT.plusHours(6), 5000, 4, COOLDOWNS, players);
    }

    @Nested
    @DisplayName("방 확정 테스트")
    class ConfirmTest {

        @Test
        @DisplayName("확정된 방은 메인 번호 그대로 MATCHED이고 인원은 참가자 수다")
        void confirmedRoomIsMatchedWithPlayerCount() {
            // when
            RunningRoom room = matchRoom(List.of(player(301, USER_A), player(302, USER_B)));

            // then
            assertThat(room.getRunningRoomId().value()).isEqualTo(125L);
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
            assertThat(room.getPlayerCount().current()).isEqualTo(2);
            assertThat(room.getPlayerCount().max()).isEqualTo(4);
            assertThat(room.getCloseAt()).isEmpty();
            assertThat(room.getCooldowns()).isEqualTo(COOLDOWNS);
        }

        @Test
        @DisplayName("참가자는 프로필 사본 · 몸무게를 가진 JOINED로 들어온다")
        void playersJoinWithProfileCopy() {
            // when
            RoomPlayer player = matchRoom(List.of(player(301, USER_A))).getPlayers().get(0);

            // then
            assertThat(player.getRunningPlayerId().value()).isEqualTo(301L);
            assertThat(player.getUserId()).isEqualTo(new UserId(USER_A));
            assertThat(player.getStatus()).isEqualTo(RunningPlayerStatus.JOINED);
            assertThat(player.getProfile()).contains(new PlayerProfile("완두콩", "profiles/a.jpg"));
            assertThat(player.getWeight().orElseThrow().kg()).isEqualByComparingTo("68.5");
            assertThat(player.isActive()).isTrue();
            assertThat(player.getEndReason()).isEmpty();
        }

        @Test
        @DisplayName("솔로 방은 마감 · 강제 종료 시각 없이 확정된다")
        void soloRoomHasNoSchedule() {
            // when
            RunningRoom room = RunningRoom.confirm(126L, RunningRoomType.SOLO, START_AT, null, null, null, 1,
                    COOLDOWNS, List.of(player(303, USER_A)));

            // then
            assertThat(room.getMatchingClosedAt()).isEmpty();
            assertThat(room.getForceFinishAt()).isEmpty();
            assertThat(room.getTargetDistance()).isEmpty();
        }

        @Test
        @DisplayName("참가자가 없으면 확정할 수 없다")
        void confirmWithoutPlayersFails() {
            // when & then -> 확정 순간 방에 남은 사람이 없는 방은 메인이 보내지 않는다
            assertThatThrownBy(() -> matchRoom(List.of()))
                    .isInstanceOf(RoomPlayersRequiredException.class);
        }

        @Test
        @DisplayName("참가자가 정원보다 많으면 확정할 수 없다")
        void confirmOverCapacityFails() {
            // when & then
            assertThatThrownBy(() -> RunningRoom.confirm(126L, RunningRoomType.SOLO, START_AT, null, null, null, 1,
                    COOLDOWNS, List.of(player(301, USER_A), player(302, USER_B))))
                    .isInstanceOf(InvalidPlayerCountException.class);
        }

        @Test
        @DisplayName("같은 사용자나 같은 참가 번호가 둘이면 확정할 수 없다")
        void confirmWithDuplicatePlayersFails() {
            // when & then
            assertThatThrownBy(() -> matchRoom(List.of(player(301, USER_A), player(302, USER_A))))
                    .isInstanceOf(DuplicateRoomPlayerException.class);
            assertThatThrownBy(() -> matchRoom(List.of(player(301, USER_A), player(301, USER_B))))
                    .isInstanceOf(DuplicateRoomPlayerException.class);
        }

        @Test
        @DisplayName("매칭 방에 마감 · 강제 종료 시각이 없거나 순서가 어긋나면 확정할 수 없다")
        void matchRoomWithInvalidScheduleFails() {
            // when & then
            assertThatThrownBy(() -> RunningRoom.confirm(125L, RunningRoomType.MATCH, START_AT, null,
                    START_AT.plusHours(6), 5000, 4, COOLDOWNS, List.of(player(301, USER_A))))
                    .isInstanceOf(InvalidRoomScheduleException.class);
            assertThatThrownBy(() -> RunningRoom.confirm(125L, RunningRoomType.INVITE, START_AT,
                    START_AT.plusMinutes(1), START_AT.plusHours(6), 5000, 4, COOLDOWNS, List.of(player(301, USER_A))))
                    .isInstanceOf(InvalidRoomScheduleException.class);
        }

        @Test
        @DisplayName("솔로 방에 마감 시각이 있으면 확정할 수 없다")
        void soloRoomWithScheduleFails() {
            // when & then
            assertThatThrownBy(() -> RunningRoom.confirm(126L, RunningRoomType.SOLO, START_AT,
                    START_AT.minusMinutes(10), null, null, 1, COOLDOWNS, List.of(player(301, USER_A))))
                    .isInstanceOf(InvalidRoomScheduleException.class);
        }
    }

    @Nested
    @DisplayName("프로필 사본 변경 테스트")
    class ChangeProfileTest {

        @Test
        @DisplayName("진행 중인 참가자의 닉네임 · 사진 key만 바뀌고 몸무게는 그대로다")
        void changeProfileOfActivePlayer() {
            // given
            RunningRoom room = matchRoom(List.of(player(301, USER_A)));

            // when
            RoomPlayer changed = room.changePlayerProfile(new UserId(USER_A), new PlayerProfile("새닉네임", null));

            // then -> 확정 뒤 바꾼 몸무게는 그 러닝에 들어가지 않는다(D-97)
            assertThat(changed.getProfile()).contains(new PlayerProfile("새닉네임", null));
            assertThat(changed.getWeight().orElseThrow().kg()).isEqualByComparingTo("68.5");
        }

        @Test
        @DisplayName("방에 없는 사용자의 프로필은 바꿀 수 없다")
        void changeProfileOfOtherUserFails() {
            // given
            RunningRoom room = matchRoom(List.of(player(301, USER_A)));

            // when & then
            assertThatThrownBy(() -> room.changePlayerProfile(new UserId(USER_B), new PlayerProfile("새닉네임", null)))
                    .isInstanceOf(NotRoomPlayerException.class);
        }

        @Test
        @DisplayName("참가가 끝난 사용자의 프로필은 바꿀 수 없다")
        void changeProfileOfEndedPlayerFails() {
            // given
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(endedDraft(301, USER_A)));

            // when & then -> 끝난 참가는 사본이 비어 있다(D-97)
            assertThatThrownBy(() -> room.changePlayerProfile(new UserId(USER_A), new PlayerProfile("새닉네임", null)))
                    .isInstanceOf(NotRoomPlayerException.class);
        }
    }

    @Nested
    @DisplayName("저장된 행에서 되살리기 테스트")
    class RestoreTest {

        @Test
        @DisplayName("끝난 방인데 닫힌 시각이 없으면 되살릴 수 없다")
        void terminalRoomWithoutCloseAtFails() {
            // when & then
            assertThatThrownBy(() -> restored(RunningRoomStatus.FINISHED, null, List.of(endedDraft(301, USER_A))))
                    .isInstanceOf(InvalidCloseAtException.class);
        }

        @Test
        @DisplayName("끝난 참가에 프로필 사본이 남아 있으면 되살릴 수 없다")
        void endedPlayerWithProfileFails() {
            // given
            PlayerDraft draft = new PlayerDraft(301L, USER_A, RunningPlayerStatus.COMPLETED, "완두콩", null,
                    null, RunningPlayerEndReason.COMPLETED, null, START_AT.plusHours(1));

            // when & then -> 러닝 DB CHECK ck_running_player_profile_cleared와 같은 규칙이다
            assertThatThrownBy(() -> restored(RunningRoomStatus.STARTED, null, List.of(draft)))
                    .isInstanceOf(InvalidPlayerProfileException.class);
        }
    }

    @Nested
    @DisplayName("시작 예약 테스트")
    class StartOnScheduleTest {

        @Test
        @DisplayName("확정된 방을 STARTED로 올리고 참가자는 JOINED 그대로 둔다 — 시작 메시지를 보낸 사람만 RUNNING이다")
        void startsRoomWithoutPlayers() {
            // given
            RunningRoom room = matchRoom(List.of(player(301, USER_A), player(302, USER_B)));

            // when
            room.startOnSchedule();

            // then
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
            assertThat(room.getPlayers()).extracting(RoomPlayer::getStatus)
                    .containsOnly(RunningPlayerStatus.JOINED);
        }

        @Test
        @DisplayName("닫힌 방은 다시 올리지 않는다 — 핸들러가 먼저 걸러야 하는 경우다")
        void rejectsClosedRoom() {
            // given
            RunningRoom room = restored(RunningRoomStatus.CANCELLED, START_AT, List.of(endedDraft(301, USER_A)));

            // when & then
            assertThatThrownBy(room::startOnSchedule).isInstanceOf(InvalidRoomStatusTransitionException.class);
        }

        @Test
        @DisplayName("끝나지 않은 참가가 하나라도 있으면 받을 사람이 있다")
        void hasActivePlayer() {
            // given
            RunningRoom open = restored(RunningRoomStatus.STARTED, null,
                    List.of(endedDraft(301, USER_A), activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));
            RunningRoom ended = restored(RunningRoomStatus.FINISHED, START_AT.plusHours(1),
                    List.of(endedDraft(301, USER_A)));

            // when & then
            assertThat(open.hasActivePlayer()).isTrue();
            assertThat(ended.hasActivePlayer()).isFalse();
        }
    }

    @Nested
    @DisplayName("시작 테스트")
    class StartTest {

        @Test
        @DisplayName("첫 시작이면 방은 STARTED, 그 참가자만 RUNNING이 된다")
        void firstStartStartsRoomAndPlayer() {
            // given
            RunningRoom room = matchRoom(List.of(player(301, USER_A), player(302, USER_B)));

            // when
            RoomPlayer started = room.start(new UserId(USER_A));

            // then -> 시작 시각에 앱을 켜지 않은 B는 JOINED 그대로다
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
            assertThat(started.getRunningPlayerId().value()).isEqualTo(301L);
            assertThat(started.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
            assertThat(room.activePlayerOf(new UserId(USER_B)).orElseThrow().getStatus())
                    .isEqualTo(RunningPlayerStatus.JOINED);
        }

        @Test
        @DisplayName("이미 시작한 방에 다른 참가자가 들어오면 방은 그대로고 그 참가자만 RUNNING이 된다")
        void laterPlayerJoinsStartedRoom() {
            // given
            RunningRoom room = matchRoom(List.of(player(301, USER_A), player(302, USER_B)));
            room.start(new UserId(USER_A));

            // when
            RoomPlayer started = room.start(new UserId(USER_B));

            // then
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
            assertThat(started.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
        }

        @Test
        @DisplayName("다시 붙기는 방 · 참가자 모두 바뀌지 않는다")
        void reconnectChangesNothing() {
            // given
            RunningRoom room = matchRoom(List.of(player(301, USER_A)));
            room.start(new UserId(USER_A));

            // when
            RoomPlayer started = room.start(new UserId(USER_A));

            // then
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
            assertThat(started.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING);
        }

        @Test
        @DisplayName("방에 남아 있지 않은 사용자는 시작할 수 없다")
        void nonPlayerFails() {
            // given
            RunningRoom room = matchRoom(List.of(player(301, USER_A)));

            // when & then
            assertThatThrownBy(() -> room.start(new UserId(USER_B)))
                    .isInstanceOf(NotRoomPlayerException.class);
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
        }

        @Test
        @DisplayName("끝난 방은 다시 시작할 수 없다")
        void finishedRoomFails() {
            // given
            RunningRoom room = restored(RunningRoomStatus.FINISHED, START_AT.plusHours(1),
                    List.of(activeDraft(301, USER_A, RunningPlayerStatus.RUNNING)));

            // when & then -> 핸들러가 먼저 거르므로 여기까지 오면 버그다
            assertThatThrownBy(() -> room.start(new UserId(USER_A)))
                    .isInstanceOf(InvalidRoomStatusTransitionException.class);
        }

        @Test
        @DisplayName("전이 표 밖의 참가 상태는 시작할 수 없다")
        void playerOutsideTransitionFails() {
            // given -> 끝나지 않았는데 이탈 상태인 어긋난 행
            RunningRoom room = restored(RunningRoomStatus.MATCHED, null,
                    List.of(activeDraft(301, USER_A, RunningPlayerStatus.MATCHED_LEFT_PENALTY)));

            // when & then
            assertThatThrownBy(() -> room.start(new UserId(USER_A)))
                    .isInstanceOf(InvalidPlayerStatusTransitionException.class);
        }
    }

    @Nested
    @DisplayName("끝내기 테스트")
    class FinishTest {

        private static final LocalDateTime FINISHED_AT = START_AT.plusMinutes(40);

        private RunningRoom runningRoom(RunningRoomType type, Integer targetDistance, int playerCount) {
            List<PlayerDraft> players = playerCount == 1
                    ? List.of(activeDraft(301, USER_A, RunningPlayerStatus.RUNNING))
                    : List.of(activeDraft(301, USER_A, RunningPlayerStatus.RUNNING),
                    activeDraft(302, USER_B, RunningPlayerStatus.RUNNING));
            boolean solo = type == RunningRoomType.SOLO;
            return RunningRoom.builder()
                    .runningRoomId(125L)
                    .type(type)
                    .status(RunningRoomStatus.STARTED)
                    .startAt(START_AT)
                    .matchingClosedAt(solo ? null : START_AT.minusMinutes(10))
                    .forceFinishAt(solo ? null : START_AT.plusHours(6))
                    .targetDistance(targetDistance)
                    .currentPlayerCount(playerCount)
                    .maxPlayerCount(4)
                    .leaveCooldownSeconds(600)
                    .earlyFinishCooldownSeconds(1200)
                    .players(players)
                    .build();
        }

        @Test
        @DisplayName("목표를 채우면 COMPLETED · 끝난 이유 COMPLETED이고 프로필 · 몸무게 사본을 지운다")
        void reachingTargetCompletes() {
            // given
            RunningRoom room = runningRoom(RunningRoomType.MATCH, 5000, 2);

            // when
            RoomPlayer finished = room.finish(new UserId(USER_A), 5000, false, 0.8, FINISHED_AT);

            // then -> 끝난 참가는 프로필을 남기지 않는다(D-97). 인원은 줄지 않는다
            assertThat(finished.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
            assertThat(finished.getEndReason()).contains(RunningPlayerEndReason.COMPLETED);
            assertThat(finished.getDeletedAt()).contains(FINISHED_AT);
            assertThat(finished.getCooldownUntil()).isEmpty();
            assertThat(finished.getProfile()).isEmpty();
            assertThat(finished.getWeight()).isEmpty();
            assertThat(finished.isActive()).isFalse();
            assertThat(room.getPlayerCount().current()).isEqualTo(2);
        }

        @Test
        @DisplayName("목표 도달 자동 종료면 끝난 이유가 GOAL_REACHED다")
        void goalReachedOnAutoFinish() {
            // given
            RunningRoom room = runningRoom(RunningRoomType.MATCH, 5000, 2);

            // when
            RoomPlayer finished = room.finish(new UserId(USER_A), 5000, true, 0.8, FINISHED_AT);

            // then -> 최종 상태는 확정 거리로만 정하고, 어느 길로 끝났는지는 끝난 이유만 가른다
            assertThat(finished.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
            assertThat(finished.getEndReason()).contains(RunningPlayerEndReason.GOAL_REACHED);
        }

        @Test
        @DisplayName("목표 없는 솔로는 거리와 무관하게 완주다")
        void soloWithoutTargetCompletes() {
            // given
            RunningRoom room = runningRoom(RunningRoomType.SOLO, null, 1);

            // when
            RoomPlayer finished = room.finish(new UserId(USER_A), 0, false, 0.8, FINISHED_AT);

            // then -> 비율을 잴 기준이 없다
            assertThat(finished.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
            assertThat(finished.getEndReason()).contains(RunningPlayerEndReason.COMPLETED);
        }

        @Test
        @DisplayName("매칭 방에서 목표의 80% 미만으로 끝내면 페널티 · 방의 조기 종료 쿨다운으로 끝나는 시각을 남긴다")
        void earlyFinishBelowRatioIsPenalized() {
            // given
            RunningRoom room = runningRoom(RunningRoomType.MATCH, 5000, 2);

            // when
            RoomPlayer finished = room.finish(new UserId(USER_A), 3990, false, 0.8, FINISHED_AT);

            // then -> 쿨다운 길이는 방 확정이 실어 온 값(1200초)이다 — 메인 설정이 아니다
            assertThat(finished.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_PENALTY);
            assertThat(finished.getEndReason()).contains(RunningPlayerEndReason.EARLY_FINISH);
            assertThat(finished.getCooldownUntil()).contains(FINISHED_AT.plusSeconds(1200));
        }

        @Test
        @DisplayName("80% 이상이면 목표에 못 미쳐도 페널티가 없다")
        void earlyFinishAtRatioIsNotPenalized() {
            // given
            RunningRoom room = runningRoom(RunningRoomType.MATCH, 5000, 2);

            // when
            RoomPlayer finished = room.finish(new UserId(USER_A), 4000, false, 0.8, FINISHED_AT);

            // then
            assertThat(finished.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
            assertThat(finished.getEndReason()).contains(RunningPlayerEndReason.EARLY_FINISH);
            assertThat(finished.getCooldownUntil()).isEmpty();
        }

        @Test
        @DisplayName("초대 방 · 혼자 남은 매칭 방은 비율이 낮아도 페널티가 없다")
        void inviteOrSingleRoomIsNotPenalized() {
            // given
            RunningRoom invite = runningRoom(RunningRoomType.INVITE, 5000, 2);
            RunningRoom single = runningRoom(RunningRoomType.MATCH, 5000, 1);

            // when
            RoomPlayer inInvite = invite.finish(new UserId(USER_A), 100, false, 0.8, FINISHED_AT);
            RoomPlayer inSingle = single.finish(new UserId(USER_A), 100, false, 0.8, FINISHED_AT);

            // then -> 친구끼리인 초대 방과 곤란해지는 상대가 없는 방은 제재하지 않는다(메인과 같은 기준)
            assertThat(inInvite.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
            assertThat(inSingle.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
        }

        @Test
        @DisplayName("이미 끝난 참가는 끝낼 수 없다")
        void finishingEndedPlayerFails() {
            // given
            RunningRoom room = runningRoom(RunningRoomType.MATCH, 5000, 2);
            room.finish(new UserId(USER_A), 5000, false, 0.8, FINISHED_AT);

            // when & then -> 끝난 참가는 핸들러가 먼저 걸러 ack만 다시 보낸다 — 여기까지 오면 그 검사가 샌 것이다
            assertThatThrownBy(() -> room.finish(new UserId(USER_A), 5000, false, 0.8, FINISHED_AT))
                    .isInstanceOf(NotRoomPlayerException.class);
        }

        @Test
        @DisplayName("시작하지 않은 참가(JOINED)는 끝낼 수 없다")
        void finishingJoinedPlayerFails() {
            // given
            RunningRoom room = restored(RunningRoomStatus.STARTED, null,
                    List.of(activeDraft(301, USER_A, RunningPlayerStatus.JOINED)));

            // when & then
            assertThatThrownBy(() -> room.finish(new UserId(USER_A), 5000, false, 0.8, FINISHED_AT))
                    .isInstanceOf(InvalidPlayerStatusTransitionException.class);
        }

        @Test
        @DisplayName("끝난 참가도 playerOf로 찾는다")
        void playerOfFindsEndedPlayer() {
            // given
            RunningRoom room = runningRoom(RunningRoomType.MATCH, 5000, 2);
            room.finish(new UserId(USER_A), 5000, false, 0.8, FINISHED_AT);

            // when & then -> 끝내기를 다시 보내면 ack를 다시 보내야 하므로 끝난 참가도 찾아야 한다
            assertThat(room.playerOf(new UserId(USER_A))).isPresent();
            assertThat(room.activePlayerOf(new UserId(USER_A))).isEmpty();
        }
    }

    @Nested
    @DisplayName("방 닫기 테스트")
    class CloseTest {

        private static final LocalDateTime CLOSED_AT = START_AT.plusMinutes(40);

        @Test
        @DisplayName("달리는 사람이 남아 있는지 본다 — 시작하지 않은 JOINED는 세지 않는다")
        void hasRunningPlayerIgnoresJoined() {
            // given
            RunningRoom running = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.RUNNING),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));
            RunningRoom onlyJoined = restored(RunningRoomStatus.STARTED, null, List.of(
                    endedDraft(301, USER_A),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when & then -> 마지막 러너가 끝내면 JOINED가 남아도 방을 닫는다
            assertThat(running.hasRunningPlayer()).isTrue();
            assertThat(onlyJoined.hasRunningPlayer()).isFalse();
        }

        @Test
        @DisplayName("유효 기록이 있으면 FINISHED, 없으면 CANCELLED로 닫고 닫힌 시각을 남긴다")
        void closeByRecordExistence() {
            // given
            RunningRoom withRecord = restored(RunningRoomStatus.STARTED, null, List.of(endedDraft(301, USER_A)));
            RunningRoom withoutRecord = restored(RunningRoomStatus.STARTED, null, List.of(endedDraft(301, USER_A)));

            // when
            withRecord.close(true, CLOSED_AT);
            withoutRecord.close(false, CLOSED_AT);

            // then -> 시작만 눌렀거나 몇십 미터 만에 그만둔 방을 완료로 남기지 않는다
            assertThat(withRecord.getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
            assertThat(withRecord.getCloseAt()).contains(CLOSED_AT);
            assertThat(withoutRecord.getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
            assertThat(withoutRecord.getCloseAt()).contains(CLOSED_AT);
        }

        @Test
        @DisplayName("이미 닫힌 방은 다시 닫지 못한다")
        void closingClosedRoomFails() {
            // given
            RunningRoom room = restored(RunningRoomStatus.FINISHED, CLOSED_AT, List.of(endedDraft(301, USER_A)));

            // when & then
            assertThatThrownBy(() -> room.close(true, CLOSED_AT.plusMinutes(1)))
                    .isInstanceOf(InvalidRoomStatusTransitionException.class);
        }
    }

    @Nested
    @DisplayName("확정 뒤 이탈 테스트")
    class LeaveTest {

        private static final LocalDateTime LEFT_AT = START_AT.minusMinutes(5);

        @Test
        @DisplayName("2인 매칭 방에서 나가면 제재 이탈로 끝나고 인원이 하나 준다 — 방은 열린 채다")
        void leavesWithPenaltyAndShrinks() {
            // given
            RunningRoom room = restored(RunningRoomStatus.MATCHED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.JOINED),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when
            RoomPlayer left = room.leave(new UserId(USER_B), LEFT_AT);

            // then -> 쿨다운은 이탈 쪽 값이고, 끝난 참가는 프로필 사본을 남기지 않는다
            assertThat(left.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
            assertThat(left.getEndReason()).contains(RunningPlayerEndReason.LEFT_AFTER_CONFIRM);
            assertThat(left.getCooldownUntil()).contains(LEFT_AT.plusSeconds(1200));
            assertThat(left.getDeletedAt()).contains(LEFT_AT);
            assertThat(left.getProfile()).isEmpty();
            assertThat(room.getPlayerCount().current()).isEqualTo(1);
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
            assertThat(room.getCloseAt()).isEmpty();
        }

        @Test
        @DisplayName("혼자 남은 사람이 나가면 제재 없이 끝나고 방이 취소로 닫힌다")
        void lastOneLeavesWithoutPenaltyAndCancels() {
            // given -> 상대가 먼저 나가 인원이 1이다
            RunningRoom room = RunningRoom.builder()
                    .runningRoomId(125L).type(RunningRoomType.MATCH).status(RunningRoomStatus.MATCHED)
                    .startAt(START_AT).matchingClosedAt(START_AT.minusMinutes(10)).forceFinishAt(START_AT.plusHours(6))
                    .targetDistance(5000).currentPlayerCount(1).maxPlayerCount(4)
                    .leaveCooldownSeconds(1200).earlyFinishCooldownSeconds(1200)
                    .players(List.of(endedLeftDraft(302, USER_B), activeDraft(301, USER_A, RunningPlayerStatus.JOINED)))
                    .build();

            // when
            RoomPlayer left = room.leave(new UserId(USER_A), LEFT_AT);

            // then
            assertThat(left.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY);
            assertThat(left.getCooldownUntil()).isEmpty();
            assertThat(room.getPlayerCount().current()).isZero();
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
            assertThat(room.getCloseAt()).contains(LEFT_AT);
        }

        @Test
        @DisplayName("초대 방은 제재하지 않는다")
        void noPenaltyInInviteRoom() {
            // given
            RunningRoom room = restored(RunningRoomType.INVITE, RunningRoomStatus.MATCHED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.JOINED),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when & then
            assertThat(room.leave(new UserId(USER_B), LEFT_AT).getStatus())
                    .isEqualTo(RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY);
        }

        @Test
        @DisplayName("방이 시작됐어도 아직 시작하지 않았으면 나갈 수 있다")
        void joinedLeavesStartedRoom() {
            // given -> 철수는 뛰는 중, 영희는 아직 붙지 않았다
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.RUNNING),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when
            RoomPlayer left = room.leave(new UserId(USER_B), START_AT.plusMinutes(3));

            // then -> 뛰는 사람이 남아 방은 STARTED 그대로다
            assertThat(left.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.STARTED);
            assertThat(room.getPlayerCount().current()).isEqualTo(1);
        }

        @Test
        @DisplayName("뛰는 사람은 나가지 못하고 방 · 인원도 그대로다 — 끝내기로 그만둔다")
        void runnerCannotLeave() {
            // given
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.RUNNING),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when & then
            assertThatThrownBy(() -> room.leave(new UserId(USER_A), START_AT.plusMinutes(3)))
                    .isInstanceOf(InvalidPlayerStatusTransitionException.class);
            assertThat(room.getPlayerCount().current()).isEqualTo(2);
            assertThat(room.activePlayerOf(new UserId(USER_A))).isPresent();
        }

        @Test
        @DisplayName("이미 나간 사람 · 참가자가 아닌 사람은 나가지 못한다")
        void endedPlayerCannotLeave() {
            // given
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    endedDraft(301, USER_A),
                    activeDraft(302, USER_B, RunningPlayerStatus.RUNNING)));

            // when & then
            assertThatThrownBy(() -> room.leave(new UserId(USER_A), START_AT.plusMinutes(3)))
                    .isInstanceOf(NotRoomPlayerException.class);
            assertThatThrownBy(() -> room.leave(new UserId(UUID.fromString("01a0f2d4-6180-7000-8000-446655440099")), START_AT.plusMinutes(3)))
                    .isInstanceOf(NotRoomPlayerException.class);
        }

        @Test
        @DisplayName("닫힌 방에서는 나가지 못한다")
        void cannotLeaveClosedRoom() {
            // given -> 남은 JOINED는 강제 종료 정리가 노쇼로 끝낸다
            RunningRoom room = restored(RunningRoomStatus.FINISHED, START_AT.plusHours(1), List.of(
                    endedDraft(301, USER_A),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when & then
            assertThatThrownBy(() -> room.leave(new UserId(USER_B), START_AT.plusHours(2)))
                    .isInstanceOf(InvalidRoomStatusTransitionException.class);
        }
    }

    @Nested
    @DisplayName("노쇼 정리 테스트")
    class LeaveNoShowsTest {

        private static final LocalDateTime LEFT_AT = START_AT.plusHours(6);
        private static final UUID USER_C = UUID.fromString("01a0f2d4-6180-7000-8000-446655440017");

        @Test
        @DisplayName("한 번도 시작하지 않은 참가만 노쇼로 끝내고 인원은 줄이지 않는다")
        void leavesOnlyJoined() {
            // given -> 2인 매칭 방 — 한 명은 뛰고 있고 한 명은 시작하지 않았다
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.RUNNING),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when
            List<RoomPlayer> noShows = room.leaveNoShows(LEFT_AT);

            // then -> 확정 인원이 둘이라 상대를 곤란하게 만든 것이다. 쿨다운은 이탈 쪽 값을 쓴다
            assertThat(noShows).singleElement().satisfies(noShow -> {
                assertThat(noShow.getUserId()).isEqualTo(new UserId(USER_B));
                assertThat(noShow.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
                assertThat(noShow.getEndReason()).contains(RunningPlayerEndReason.NO_SHOW);
                assertThat(noShow.getCooldownUntil()).contains(LEFT_AT.plusSeconds(1200));
                assertThat(noShow.getDeletedAt()).contains(LEFT_AT);
            });
            assertThat(room.runners()).containsExactly(new UserId(USER_A));
            assertThat(room.getPlayerCount().current()).isEqualTo(2);
            assertThat(room.hasNoShow()).isFalse();
        }

        @Test
        @DisplayName("제재 여부는 순회 전에 굳혀 전원에게 같게 적용한다")
        void freezesPenaltyBeforeLoop() {
            // given -> 2인 방에서 둘 다 안 나타났다. 처리하면서 세면 뒤쪽만 1인 방으로 보여 면제받는다
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.JOINED),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when
            List<RoomPlayer> noShows = room.leaveNoShows(LEFT_AT);

            // then
            assertThat(noShows).extracting(RoomPlayer::getStatus)
                    .containsOnly(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
        }

        @Test
        @DisplayName("확정 인원이 하나면 제재하지 않는다")
        void noPenaltyForSinglePlayerRoom() {
            // given -> 안 나타나도 곤란해지는 상대가 없다
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.JOINED)));

            // when
            List<RoomPlayer> noShows = room.leaveNoShows(LEFT_AT);

            // then
            assertThat(noShows).singleElement().satisfies(noShow -> {
                assertThat(noShow.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY);
                assertThat(noShow.getCooldownUntil()).isEmpty();
            });
        }

        @Test
        @DisplayName("초대 방은 제재하지 않는다")
        void noPenaltyForInviteRoom() {
            // given -> 매칭 방이었으면 둘 다 제재 대상이다
            RunningRoom room = restored(RunningRoomType.INVITE, RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.JOINED),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when
            List<RoomPlayer> noShows = room.leaveNoShows(LEFT_AT);

            // then
            assertThat(noShows).extracting(RoomPlayer::getStatus)
                    .containsOnly(RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY);
        }

        @Test
        @DisplayName("이미 닫힌 방에 남은 참가도 끝낸다 — 남겨 두면 다음 러닝을 막는다")
        void leavesJoinedInClosedRoom() {
            // given -> 뛴 사람이 끝내 방은 FINISHED인데 시작하지 않은 사람이 남았다
            RunningRoom room = restored(RunningRoomStatus.FINISHED, LEFT_AT.minusMinutes(5), List.of(
                    endedDraft(301, USER_A),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when
            List<RoomPlayer> noShows = room.leaveNoShows(LEFT_AT);

            // then -> 방 상태는 그대로다
            assertThat(noShows).extracting(RoomPlayer::getUserId).containsExactly(new UserId(USER_B));
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.FINISHED);
        }

        @Test
        @DisplayName("끝난 참가와 뛰는 참가는 노쇼로 보지 않는다")
        void hasNoShowIgnoresEndedAndRunning() {
            // given
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    endedDraft(301, USER_A),
                    activeDraft(302, USER_B, RunningPlayerStatus.RUNNING),
                    activeDraft(303, USER_C, RunningPlayerStatus.RUNNING)));

            // when & then
            assertThat(room.hasNoShow()).isFalse();
            assertThat(room.leaveNoShows(LEFT_AT)).isEmpty();
            assertThat(room.runners()).containsExactly(new UserId(USER_B), new UserId(USER_C));
        }
    }

    @Nested
    @DisplayName("탈퇴 정산 테스트")
    class AccountDeletionTest {

        private static final LocalDateTime LEFT_AT = START_AT.minusMinutes(5);
        private static final LocalDateTime FINISHED_AT = START_AT.plusMinutes(40);

        @Test
        @DisplayName("시작 전 참가는 확정 뒤 이탈과 같이 나가지만 끝난 이유는 탈퇴 정산이고 쿨다운은 없다")
        void leavesWithoutCooldown() {
            // given
            RunningRoom room = restored(RunningRoomStatus.MATCHED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.JOINED),
                    activeDraft(302, USER_B, RunningPlayerStatus.JOINED)));

            // when
            RoomPlayer left = room.leaveForAccountDeletion(new UserId(USER_B), LEFT_AT);

            // then -> 제재 여부는 최종 상태에만 남는다. 곧 지워질 사용자라 막을 다음 신청이 없다
            assertThat(left.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_PENALTY);
            assertThat(left.getEndReason()).contains(RunningPlayerEndReason.ACCOUNT_DELETION);
            assertThat(left.getCooldownUntil()).isEmpty();
            assertThat(left.getDeletedAt()).contains(LEFT_AT);
            assertThat(left.getProfile()).isEmpty();
            assertThat(room.getPlayerCount().current()).isEqualTo(1);
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.MATCHED);
        }

        @Test
        @DisplayName("혼자 남은 사람이 탈퇴하면 제재 없이 끝나고 방이 취소로 닫힌다")
        void lastOneCancelsRoom() {
            // given -> 혼자 달리기는 모집 마감 · 강제 종료 시각이 없다
            RunningRoom room = RunningRoom.builder()
                    .runningRoomId(125L).type(RunningRoomType.SOLO).status(RunningRoomStatus.MATCHED)
                    .startAt(START_AT).currentPlayerCount(1).maxPlayerCount(1)
                    .leaveCooldownSeconds(1200).earlyFinishCooldownSeconds(1200)
                    .players(List.of(activeDraft(301, USER_A, RunningPlayerStatus.JOINED)))
                    .build();

            // when
            RoomPlayer left = room.leaveForAccountDeletion(new UserId(USER_A), LEFT_AT);

            // then
            assertThat(left.getStatus()).isEqualTo(RunningPlayerStatus.MATCHED_LEFT_NO_PENALTY);
            assertThat(room.getStatus()).isEqualTo(RunningRoomStatus.CANCELLED);
            assertThat(room.getCloseAt()).contains(LEFT_AT);
        }

        @Test
        @DisplayName("뛰는 사람은 이탈로 정산하지 못한다 — 끝내기로 정산한다")
        void runnerCannotLeave() {
            // given
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.RUNNING)));

            // when & then
            assertThatThrownBy(() -> room.leaveForAccountDeletion(new UserId(USER_A), START_AT.plusMinutes(3)))
                    .isInstanceOf(InvalidPlayerStatusTransitionException.class);
            assertThat(room.getPlayerCount().current()).isEqualTo(1);
        }

        @Test
        @DisplayName("뛰던 참가가 목표를 채웠으면 COMPLETED · 끝난 이유는 탈퇴 정산이다")
        void runnerCompletes() {
            // given
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.RUNNING),
                    activeDraft(302, USER_B, RunningPlayerStatus.RUNNING)));

            // when
            RoomPlayer finished = room.finishForAccountDeletion(new UserId(USER_A), 5000, 0.8, FINISHED_AT);

            // then
            assertThat(finished.getStatus()).isEqualTo(RunningPlayerStatus.COMPLETED);
            assertThat(finished.getEndReason()).contains(RunningPlayerEndReason.ACCOUNT_DELETION);
            assertThat(finished.getCooldownUntil()).isEmpty();
            assertThat(finished.getDeletedAt()).contains(FINISHED_AT);
        }

        @Test
        @DisplayName("뛰던 참가가 80% 미만이면 제재 이탈 상태지만 쿨다운은 없다")
        void runnerLeavesWithPenaltyStatusOnly() {
            // given
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.RUNNING),
                    activeDraft(302, USER_B, RunningPlayerStatus.RUNNING)));

            // when
            RoomPlayer finished = room.finishForAccountDeletion(new UserId(USER_A), 3000, 0.8, FINISHED_AT);

            // then -> 인원은 끝내기처럼 줄지 않는다
            assertThat(finished.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_PENALTY);
            assertThat(finished.getEndReason()).contains(RunningPlayerEndReason.ACCOUNT_DELETION);
            assertThat(finished.getCooldownUntil()).isEmpty();
            assertThat(room.getPlayerCount().current()).isEqualTo(2);
        }

        @Test
        @DisplayName("혼자 뛰던 매칭 방에서 80% 미만이면 제재 없는 이탈이다")
        void soleRunnerLeavesWithoutPenalty() {
            // given
            RunningRoom room = restored(RunningRoomStatus.STARTED, null, List.of(
                    activeDraft(301, USER_A, RunningPlayerStatus.RUNNING)));

            // when
            RoomPlayer finished = room.finishForAccountDeletion(new UserId(USER_A), 1000, 0.8, FINISHED_AT);

            // then
            assertThat(finished.getStatus()).isEqualTo(RunningPlayerStatus.RUNNING_LEFT_NO_PENALTY);
        }
    }

    private static PlayerDraft activeDraft(long id, UUID userId, RunningPlayerStatus status) {
        return new PlayerDraft(id, userId, status, "완두콩", null, new BigDecimal("68.5"), null, null, null);
    }

    private static PlayerDraft endedLeftDraft(long id, UUID userId) {
        return new PlayerDraft(id, userId, RunningPlayerStatus.MATCHED_LEFT_PENALTY, null, null, null,
                RunningPlayerEndReason.LEFT_AFTER_CONFIRM, START_AT.minusMinutes(1), START_AT.minusMinutes(8));
    }

    private static PlayerDraft endedDraft(long id, UUID userId) {
        return new PlayerDraft(id, userId, RunningPlayerStatus.COMPLETED, null, null, null,
                RunningPlayerEndReason.COMPLETED, null, START_AT.plusHours(1));
    }

    private static RunningRoom restored(RunningRoomStatus status, LocalDateTime closeAt, List<PlayerDraft> players) {
        return restored(RunningRoomType.MATCH, status, closeAt, players);
    }

    private static RunningRoom restored(RunningRoomType type, RunningRoomStatus status, LocalDateTime closeAt,
                                        List<PlayerDraft> players) {
        return RunningRoom.builder()
                .runningRoomId(125L)
                .type(type)
                .status(status)
                .startAt(START_AT)
                .matchingClosedAt(START_AT.minusMinutes(10))
                .forceFinishAt(START_AT.plusHours(6))
                .closeAt(closeAt)
                .targetDistance(5000)
                .currentPlayerCount(players.size())
                .maxPlayerCount(4)
                .leaveCooldownSeconds(1200)
                .earlyFinishCooldownSeconds(1200)
                .players(players)
                .build();
    }
}
