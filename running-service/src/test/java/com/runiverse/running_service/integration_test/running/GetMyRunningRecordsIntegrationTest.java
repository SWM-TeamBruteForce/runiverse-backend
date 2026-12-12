package com.runiverse.running_service.integration_test.running;

import com.runiverse.running_service.application.auth.command.signup.SignUpCommand;
import com.runiverse.running_service.application.auth.command.signup.SignUpHandler;
import com.runiverse.running_service.application.running.command.solo.OpenSoloRoomCommand;
import com.runiverse.running_service.application.running.command.solo.OpenSoloRoomHandler;
import com.runiverse.running_service.application.running.query.record.GetMyRunningRecordsHandler;
import com.runiverse.running_service.application.running.query.record.GetMyRunningRecordsQuery;
import com.runiverse.running_service.application.running.query.record.GetMyRunningRecordsResult;
import com.runiverse.running_service.application.user.command.onboarding.CompleteOnboardingCommand;
import com.runiverse.running_service.application.user.command.onboarding.CompleteOnboardingHandler;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.record.RunningRecord;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomType;
import com.runiverse.running_service.integration_test.IntegrationTestSupport;
import com.runiverse.running_service.integration_test.fake.FakeRecordCardViewUrlGenerator;
import com.runiverse.running_service.integration_test.fake.InMemoryRunningRecordListStore;
import com.runiverse.running_service.integration_test.fake.RoomConfirmedPublishers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("내 러닝 기록 목록 조회 통합 테스트")
public class GetMyRunningRecordsIntegrationTest extends IntegrationTestSupport {

    private static final String PASSWORD = "Password123!";
    private static final String EMAIL = "runner@runiverse.com";
    private static final String OTHER_EMAIL = "other@runiverse.com";
    private static final String NICKNAME = "러너킴";
    private static final String OTHER_NICKNAME = "구경꾼";
    private static final int AVG_PACE = 330;
    private static final BigDecimal WEIGHT = new BigDecimal("70.0");
    private static final LocalDate FIRST_DAY = LocalDate.of(2026, 8, 27);
    private static final LocalDate SECOND_DAY = FIRST_DAY.plusDays(1);
    private static final LocalDateTime FIRST_START = FIRST_DAY.atTime(19, 0);
    // 하루의 끝에 걸친 러닝 — to 날짜가 그날 자정까지 포함하는지 본다
    private static final LocalDateTime LATE_NIGHT_START = SECOND_DAY.atTime(23, 50);
    // 약 1,000m — 10m 구간 100개
    private static final int SPLIT_COUNT = 100;

    private SignUpHandler signUpHandler;
    private CompleteOnboardingHandler completeOnboardingHandler;
    private OpenSoloRoomHandler openSoloRoomHandler;
    private GetMyRunningRecordsHandler handler;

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
        handler = new GetMyRunningRecordsHandler(
                new InMemoryRunningRecordListStore(runningStore, runningRecordStore), // LoadMyRunningRecordsPort
                recordIds -> Map.of(),                                                  // LoadSegmentPolylinesPort
                new FakeRecordCardViewUrlGenerator()                                    // GenerateRecordCardViewUrlPort
        );
    }

    @Test
    @DisplayName("끝낸 러닝은 그날의 목록에 기록 값 그대로 한 건 실린다")
    void listsFinishedRunningOfTheDay() {
        // given -> 약 1,000m를 뛴 결과가 세션에서 왔다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long runningRoomId = finishedRunning(userId, FIRST_START);
        RunningRecord record = runningRecordStore.find(runningRoomId, new UserId(userId))
                .orElseThrow();

        // when
        List<GetMyRunningRecordsResult.RunningRecord> records = recordsOf(userId, FIRST_DAY, FIRST_DAY);

        // then -> 솔로 방은 본인 혼자 출발한다
        assertThat(records).hasSize(1);
        GetMyRunningRecordsResult.RunningRecord listed = records.get(0);
        assertThat(listed.runningRecordId()).isNotNull();
        assertThat(listed.runningRoomId()).isEqualTo(runningRoomId);
        assertThat(listed.type()).isEqualTo(RunningRoomType.SOLO);
        assertThat(listed.playerCount()).isEqualTo(1);
        assertThat(listed.startedAt()).isEqualTo(record.getPeriod().startAt());
        assertThat(listed.totalDistanceMeters()).isEqualTo(record.getTotalDistance().meters());
        assertThat(listed.totalDurationSeconds()).isEqualTo(record.getTotalDuration().seconds());
        assertThat(listed.averagePaceSecondsPerKm()).isEqualTo(record.getAvgPace().secondsPerKm());
    }

    @Test
    @DisplayName("기간은 시작 시각으로 거르고 to 날짜는 그날 끝까지 포함한다")
    void filtersByStartDateInclusive() {
        // given -> 첫날 저녁, 다음 날 자정 직전에 한 번씩 뛰었다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        Long firstRoomId = finishedRunning(userId, FIRST_START);
        Long lateNightRoomId = finishedRunning(userId, LATE_NIGHT_START);

        // when & then
        assertThat(recordsOf(userId, FIRST_DAY, FIRST_DAY))
                .extracting(GetMyRunningRecordsResult.RunningRecord::runningRoomId)
                .containsExactly(firstRoomId);
        assertThat(recordsOf(userId, SECOND_DAY, SECOND_DAY))
                .extracting(GetMyRunningRecordsResult.RunningRecord::runningRoomId)
                .containsExactly(lateNightRoomId);
        assertThat(recordsOf(userId, FIRST_DAY, SECOND_DAY))
                .extracting(GetMyRunningRecordsResult.RunningRecord::runningRoomId)
                .containsExactly(firstRoomId, lateNightRoomId);
    }

    @Test
    @DisplayName("결과가 아직 오지 않은 러닝은 기록이 없어 목록에 없다")
    void excludesRunningWithoutResult() {
        // given -> 솔로 방을 열었지만 세션이 결과를 보내기 전이다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        openSoloRoomHandler.handle(new OpenSoloRoomCommand(userId));

        // when & then
        assertThat(recordsOf(userId, LocalDate.now(), LocalDate.now())).isEmpty();
    }

    @Test
    @DisplayName("다른 사용자의 기록은 섞이지 않는다")
    void doesNotLeakOtherUsersRecords() {
        // given -> 같은 날 각자 뛰었다
        UUID userId = onboardedUser(EMAIL, NICKNAME);
        UUID otherUserId = onboardedUser(OTHER_EMAIL, OTHER_NICKNAME);
        Long myRoomId = finishedRunning(userId, FIRST_START);
        finishedRunning(otherUserId, FIRST_START);

        // when & then
        assertThat(recordsOf(userId, FIRST_DAY, FIRST_DAY))
                .extracting(GetMyRunningRecordsResult.RunningRecord::runningRoomId)
                .containsExactly(myRoomId);
    }

    private List<GetMyRunningRecordsResult.RunningRecord> recordsOf(UUID userId, LocalDate from,
                                                                    LocalDate to) {
        return handler.handle(new GetMyRunningRecordsQuery(userId, from, to)).runningRecords();
    }

    private UUID onboardedUser(String email, String nickname) {
        UUID userId = signUpHandler.handle(
                new SignUpCommand(issueVerificationTicket(email), PASSWORD)).userId();
        completeOnboardingHandler.handle(new CompleteOnboardingCommand(
                userId, nickname, "MALE", LocalDate.of(1998, 5, 20),
                AVG_PACE, WEIGHT, new BigDecimal("175.0")));
        return userId;
    }

    // 솔로 방을 열고 세션이 보낸 완주 결과를 반영한다 — 기록의 시작 시각으로 날짜가 갈린다
    private Long finishedRunning(UUID userId, LocalDateTime recordStart) {
        Long runningRoomId = openSoloRoomHandler.handle(
                new OpenSoloRoomCommand(userId)).runningRoomId();
        applySessionResult(runningRoomId, userId, RunningPlayerStatus.COMPLETED,
                northwardRecord(runningRoomId, userId, recordStart, SPLIT_COUNT), RunningRoomStatus.FINISHED);
        return runningRoomId;
    }
}
