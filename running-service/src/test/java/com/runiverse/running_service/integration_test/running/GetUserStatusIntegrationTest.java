package com.runiverse.running_service.integration_test.running;

import com.runiverse.running_service.application.running.common.SessionRoomStartPolicy;
import com.runiverse.running_service.application.auth.command.signup.SignUpCommand;
import com.runiverse.running_service.application.auth.command.signup.SignUpHandler;
import com.runiverse.running_service.application.match.common.InviteProperties;
import com.runiverse.running_service.application.match.common.InviteStartPolicy;
import com.runiverse.running_service.application.match.common.MatchProperties;
import com.runiverse.running_service.application.match.common.RecruitmentClosePolicy;
import com.runiverse.running_service.application.running.command.solo.OpenSoloRoomCommand;
import com.runiverse.running_service.application.running.command.solo.OpenSoloRoomHandler;
import com.runiverse.running_service.application.running.query.status.GetUserStatusHandler;
import com.runiverse.running_service.application.running.query.status.GetUserStatusQuery;
import com.runiverse.running_service.application.running.query.status.GetUserStatusResult;
import com.runiverse.running_service.application.running.query.status.UserRunningStatus;
import com.runiverse.running_service.application.user.command.onboarding.CompleteOnboardingCommand;
import com.runiverse.running_service.application.user.command.onboarding.CompleteOnboardingHandler;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.RunningPlayer;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.room.RunningRoom;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_service.integration_test.IntegrationTestSupport;
import com.runiverse.running_service.integration_test.fake.InMemoryMatchCooldownStore;
import com.runiverse.running_service.integration_test.fake.RoomConfirmedPublishers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static java.time.temporal.ChronoUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

@DisplayName("유저 현재 상태 조회 통합 테스트")
public class GetUserStatusIntegrationTest extends IntegrationTestSupport {

    private static final String PASSWORD = "Password123!";
    private static final String EMAIL = "runner@runiverse.com";
    private static final String OTHER_EMAIL = "other@runiverse.com";
    private static final String NICKNAME = "러너킴";
    private static final String OTHER_NICKNAME = "구경꾼";
    private static final int AVG_PACE = 330;
    private static final BigDecimal WEIGHT = new BigDecimal("70.0");
    private static final int TARGET_DISTANCE = 5_000;

    // 운영 설정과 같은 값
    private static final Duration CLOSE_OFFSET = Duration.ofMinutes(10);
    private static final Duration COOLDOWN = Duration.ofMinutes(20);
    private static final MatchProperties MATCH_PROPERTIES = new MatchProperties(
            CLOSE_OFFSET, Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofHours(6), 10, COOLDOWN,
            LocalTime.of(18, 0), LocalTime.of(22, 0), Duration.ofMinutes(60), List.of(3_000, 5_000, 10_000));
    private static final InviteProperties INVITE_PROPERTIES = new InviteProperties(
            Duration.ofMinutes(10), Duration.ofMinutes(1), 1_000, 42_195, 5);

    private SignUpHandler signUpHandler;
    private CompleteOnboardingHandler completeOnboardingHandler;
    private OpenSoloRoomHandler openSoloRoomHandler;
    private InMemoryMatchCooldownStore matchCooldownStore;
    private GetUserStatusHandler handler;

    @BeforeEach
    void setUp() {
        signUpHandler = newSignUpHandler();
        completeOnboardingHandler = new CompleteOnboardingHandler(
                userStore,        // LoadUserByIdPort
                onboardingStore,  // ExistsOnboardingPort
                onboardingStore,  // CheckNicknameDuplicatePort
                onboardingStore   // SaveOnboardingPort
        );
        openSoloRoomHandler = new OpenSoloRoomHandler(
                runningStore,     // ExistsActiveRunningPlayerPort
                onboardingStore,  // LoadUserAvgPacePort
                runningStore,     // CreateRunningPlayerPort
                runningStore,     // CreateRunningRoomPort
                RoomConfirmedPublishers.discarding(),
                anyUser -> false   // CheckAccountDeletingPort — 탈퇴 처리 중인 사용자가 없다
        );
        matchCooldownStore = new InMemoryMatchCooldownStore();
        handler = new GetUserStatusHandler(
                runningStore,        // LoadUserStatusPort
                matchCooldownStore,  // MatchCooldownPort
                new RecruitmentClosePolicy(MATCH_PROPERTIES, new InviteStartPolicy(
                        INVITE_PROPERTIES, MATCH_PROPERTIES)),   // 모집 마감 계산
                new SessionRoomStartPolicy()
        );
    }

    @Test
    @DisplayName("신청이 없으면 IDLE이고 방 값은 비어 있다")
    void isIdleWithoutApplication() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);

        // when
        GetUserStatusResult result = statusOf(userId);

        // then
        assertThat(result.status()).isEqualTo(UserRunningStatus.IDLE);
        assertThat(result.type()).isNull();
        assertThat(result.runningRoomId()).isNull();
        assertThat(result.scheduledStartAt()).isNull();
        assertThat(result.targetDistanceMeters()).isNull();
        assertThat(result.cooldownUntil()).isNull();
    }

    @Test
    @DisplayName("솔로 방은 여는 순간이 시작이라 RUNNING이고 목표 거리는 비어 있다")
    void soloRoomIsRunningWithoutTarget() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);

        // when
        Long runningRoomId = openSoloRoomHandler.handle(
                new OpenSoloRoomCommand(userId)).runningRoomId();

        // then -> 솔로는 모집 없이 확정(MATCHED)된 채로 태어나고 시작 시각이 지금이다.
        //         세션이 맡은 방은 메인에서 STARTED가 되지 않아 시각으로 시작을 본다
        GetUserStatusResult result = statusOf(userId);
        assertThat(result.status()).isEqualTo(UserRunningStatus.RUNNING);
        assertThat(result.type()).isEqualTo(RunningRoomType.SOLO);
        assertThat(result.runningRoomId()).isEqualTo(runningRoomId);
        assertThat(result.scheduledStartAt())
                .isEqualTo(runningStore.findRoom(runningRoomId).orElseThrow().getStartAt());
        // 신청 행에는 무제한 거리가 들어 있지만 방 값이 정본이다
        assertThat(result.targetDistanceMeters()).isNull();
    }

    @Test
    @DisplayName("세션 결과가 반영되면 다시 IDLE이다")
    void becomesIdleAfterSessionResult() {
        // given -> 솔로 방을 열어 뛰는 중이다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = openSoloRoomHandler.handle(
                new OpenSoloRoomCommand(userId)).runningRoomId();
        assertThat(statusOf(userId).status()).isEqualTo(UserRunningStatus.RUNNING);

        // when -> 세션이 완주 결과를 보내 자리가 풀리고 방이 닫혔다
        applySessionResult(runningRoomId, userId, RunningPlayerStatus.COMPLETED,
                northwardRecord(runningRoomId, userId, LocalDateTime.now().minusMinutes(5), 10),
                RunningRoomStatus.FINISHED);

        // then
        GetUserStatusResult finished = statusOf(userId);
        assertThat(finished.status()).isEqualTo(UserRunningStatus.IDLE);
        assertThat(finished.runningRoomId()).isNull();
    }

    @Test
    @DisplayName("확정된 매칭 방은 시작 시각 전이면 READY다")
    void confirmedRoomBeforeStartIsReady() {
        // given -> 모집이 마감돼 MATCHED로 확정됐고 시작은 5분 뒤다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = matchingRoom(userId, LocalDateTime.now().plusMinutes(5));
        confirm(runningRoomId);

        // when & then
        assertThat(statusOf(userId).status()).isEqualTo(UserRunningStatus.READY);
    }

    @Test
    @DisplayName("확정된 매칭 방은 시작 시각이 지나면 결과가 오기 전까지 RUNNING이다")
    void confirmedRoomAfterStartIsRunning() {
        // given -> 시작 시각이 1분 지났다. 세션이 맡은 방이라 메인 방은 MATCHED, 참가자는 JOINED 그대로다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = matchingRoom(userId, LocalDateTime.now().minusMinutes(1));
        confirm(runningRoomId);

        // when
        GetUserStatusResult result = statusOf(userId);

        // then
        assertThat(result.status()).isEqualTo(UserRunningStatus.RUNNING);
        assertThat(result.runningRoomId()).isEqualTo(runningRoomId);
    }

    @Test
    @DisplayName("모집 마감 전의 매칭 방은 WAITING이고 목표 거리가 실린다")
    void matchingRoomBeforeCloseIsWaiting() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        LocalDateTime startAt = LocalDateTime.now().plusHours(1).truncatedTo(SECONDS);
        Long runningRoomId = matchingRoom(userId, startAt);

        // when
        GetUserStatusResult result = statusOf(userId);

        // then
        assertThat(result.status()).isEqualTo(UserRunningStatus.WAITING);
        assertThat(result.type()).isEqualTo(RunningRoomType.MATCH);
        assertThat(result.runningRoomId()).isEqualTo(runningRoomId);
        assertThat(result.scheduledStartAt()).isEqualTo(startAt);
        assertThat(result.targetDistanceMeters()).isEqualTo(TARGET_DISTANCE);
    }

    @Test
    @DisplayName("마감이 지났는데 아직 MATCHING인 방은 READY로 답한다")
    void matchingRoomAfterCloseIsReady() {
        // given -> 확정 예약이 아직 깨지 않아 방은 MATCHING 그대로다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        matchingRoom(userId, LocalDateTime.now().plus(CLOSE_OFFSET).minusMinutes(1));

        // when & then
        assertThat(statusOf(userId).status()).isEqualTo(UserRunningStatus.READY);
    }

    @Test
    @DisplayName("제재 쿨다운이 남아 있으면 IDLE에도 해제 시각이 실린다")
    void carriesCooldownWhileIdle() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        matchCooldownStore.start(new UserId(userId), COOLDOWN);

        // when
        GetUserStatusResult result = statusOf(userId);

        // then
        assertThat(result.status()).isEqualTo(UserRunningStatus.IDLE);
        assertThat(result.cooldownUntil())
                .isCloseTo(LocalDateTime.now().plus(COOLDOWN), within(5, SECONDS));
    }

    @Test
    @DisplayName("다른 사용자의 신청이 섞이지 않는다")
    void doesNotLeakOtherUsersApplication() {
        // given
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        UUID otherUserId = onboardedUser(OTHER_EMAIL, OTHER_NICKNAME);
        openSoloRoomHandler.handle(new OpenSoloRoomCommand(otherUserId));

        // when & then
        assertThat(statusOf(userId).status()).isEqualTo(UserRunningStatus.IDLE);
        assertThat(statusOf(otherUserId).status()).isEqualTo(UserRunningStatus.RUNNING);
    }

    private GetUserStatusResult statusOf(UUID userId) {
        return handler.handle(new GetUserStatusQuery(userId));
    }

    private UUID onboardedUser(String email, String nickname) {
        UUID userId = signUpHandler.handle(
                new SignUpCommand(issueVerificationTicket(email), PASSWORD)).userId();
        completeOnboardingHandler.handle(new CompleteOnboardingCommand(
                userId, nickname, "MALE", LocalDate.of(1998, 5, 20),
                AVG_PACE, WEIGHT, new BigDecimal("175.0")));
        return userId;
    }

    // 마감이 지난 방은 신청으로 만들 수 없어(마감 슬롯은 막힌다) 신청·방·배정 행을 직접 만든다
    private Long matchingRoom(UUID userId, LocalDateTime startAt) {
        RunningPlayer player = runningStore.create(
                RunningPlayer.request(userId, AVG_PACE, TARGET_DISTANCE, startAt));
        RunningRoom room = runningStore.create(RunningRoom.openMatch(
                new UserId(userId), player.getRunningPlayerId().orElseThrow(),
                AVG_PACE, TARGET_DISTANCE, startAt));
        return room.getRunningRoomId().orElseThrow().value();
    }

    // 모집 마감이 방을 확정(MATCHED)한 모양 — 확정 때 세션에 넘어간다
    private void confirm(Long runningRoomId) {
        LocalDateTime now = LocalDateTime.now();
        runningStore.closeIfOpen(new RunningRoomId(runningRoomId), RunningRoomStatus.MATCHED, null, now);
    }
}
