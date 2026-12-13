package com.runiverse.running_service.integration_test;

import com.runiverse.running_service.application.auth.command.emailverification.SendEmailVerificationHandler;
import com.runiverse.running_service.application.auth.command.emailverification.VerifyEmailCodeHandler;
import com.runiverse.running_service.application.auth.command.signup.SignUpHandler;
import com.runiverse.running_service.application.auth.command.signup.SignUpUserRegistrar;
import com.runiverse.running_service.integration_test.fake.FakeEmailSender;
import com.runiverse.running_service.integration_test.fake.FakeAppleOauthClient;
import com.runiverse.running_service.integration_test.fake.FakeGoogleOauthClient;
import com.runiverse.running_service.integration_test.fake.FakeKakaoOauthClient;
import com.runiverse.running_service.integration_test.fake.FakePasswordHasher;
import com.runiverse.running_service.integration_test.fake.FakeTokenProvider;
import com.runiverse.running_service.integration_test.fake.FakeUserIdGenerator;
import com.runiverse.running_service.integration_test.fake.FakeVerificationCodeGenerator;
import com.runiverse.running_service.integration_test.fake.FakeVerificationCodeHasher;
import com.runiverse.running_service.integration_test.fake.FakeVerificationTicketGenerator;
import com.runiverse.running_service.integration_test.fake.FakeVerificationTicketHasher;
import com.runiverse.running_service.integration_test.fake.InMemoryAccessTokenBlacklist;
import com.runiverse.running_service.integration_test.fake.InMemoryEmailVerificationStore;
import com.runiverse.running_service.integration_test.fake.InMemoryOnboardingStore;
import com.runiverse.running_service.integration_test.fake.InMemoryRefreshTokenStore;
import com.runiverse.running_service.integration_test.fake.InMemoryRunningRecordStore;
import com.runiverse.running_service.integration_test.fake.InMemoryRunningStore;
import com.runiverse.running_service.integration_test.fake.InMemoryUserDeviceStore;
import com.runiverse.running_service.integration_test.fake.InMemoryUserStore;
import com.runiverse.running_service.integration_test.fake.InMemoryVerificationTicketStore;
import com.runiverse.running_service.application.running.port.out.RoutePoint;
import com.runiverse.running_service.domain.common.vo.UserId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerId;
import com.runiverse.running_service.domain.running.player.vo.RunningPlayerStatus;
import com.runiverse.running_service.domain.running.record.RunningRecord;
import com.runiverse.running_service.domain.running.record.RunningRecord.SegmentDraft;
import com.runiverse.running_service.domain.running.record.RunningRecord.SplitDraft;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomId;
import com.runiverse.running_service.domain.running.room.vo.RunningRoomStatus;
import com.runiverse.running_service.support.PolylineEncoder;
import org.junit.jupiter.api.BeforeEach;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;


public abstract class IntegrationTestSupport {

    // 실제 application.properties와 같은 값으로 맞춘다
    protected static final int MAX_ATTEMPTS = 5;
    protected static final int DAILY_LIMIT = 10;

    // 세션이 끝낸 러닝의 기록 사본 — 북쪽으로 10m 구간마다 4초씩 달렸다(400초/km)
    protected static final double RECORD_START_LATITUDE = 37.5;
    protected static final double RECORD_LONGITUDE = 127.0;
    protected static final int RECORD_SPLIT_DISTANCE = 10;
    protected static final int RECORD_SPLIT_SECONDS = 4;
    protected static final int RECORD_CADENCE = 168;
    private static final double METERS_PER_DEGREE = Math.toRadians(1) * 6_371_008.8;

    protected InMemoryUserStore userStore;
    protected InMemoryRefreshTokenStore refreshTokenStore;
    protected InMemoryUserDeviceStore userDeviceStore;
    protected InMemoryOnboardingStore onboardingStore;
    protected InMemoryRunningStore runningStore;
    protected InMemoryRunningRecordStore runningRecordStore;
    protected InMemoryAccessTokenBlacklist accessTokenBlacklist;
    protected InMemoryVerificationTicketStore verificationTicketStore;
    protected InMemoryEmailVerificationStore emailVerificationStore;
    protected FakePasswordHasher passwordHasher;
    protected FakeTokenProvider tokenProvider;
    protected FakeUserIdGenerator userIdGenerator;
    protected FakeGoogleOauthClient googleOauthClient;
    protected FakeKakaoOauthClient kakaoOauthClient;
    protected FakeAppleOauthClient appleOauthClient;
    protected FakeVerificationTicketHasher verificationTicketHasher;
    protected FakeVerificationTicketGenerator verificationTicketGenerator;
    protected FakeVerificationCodeGenerator verificationCodeGenerator;
    protected FakeVerificationCodeHasher verificationCodeHasher;
    protected FakeEmailSender emailSender;

    @BeforeEach
    void setUpFakes() {
        userStore = new InMemoryUserStore();
        refreshTokenStore = new InMemoryRefreshTokenStore();
        userDeviceStore = new InMemoryUserDeviceStore();
        onboardingStore = new InMemoryOnboardingStore();
        runningStore = new InMemoryRunningStore();
        runningRecordStore = new InMemoryRunningRecordStore();
        accessTokenBlacklist = new InMemoryAccessTokenBlacklist();
        verificationTicketStore = new InMemoryVerificationTicketStore();
        emailVerificationStore = new InMemoryEmailVerificationStore(MAX_ATTEMPTS, DAILY_LIMIT);
        passwordHasher = new FakePasswordHasher();
        tokenProvider = new FakeTokenProvider();
        userIdGenerator = new FakeUserIdGenerator();
        googleOauthClient = new FakeGoogleOauthClient();
        kakaoOauthClient = new FakeKakaoOauthClient();
        appleOauthClient = new FakeAppleOauthClient();
        verificationTicketHasher = new FakeVerificationTicketHasher();
        verificationTicketGenerator = new FakeVerificationTicketGenerator();
        verificationCodeGenerator = new FakeVerificationCodeGenerator();
        verificationCodeHasher = new FakeVerificationCodeHasher();
        emailSender = new FakeEmailSender();
    }

    // 조립할 fake가 많고 여러 테스트가 가입부터 시작하므로 여기서 한 번만 엮는다
    protected SignUpHandler newSignUpHandler() {
        SignUpUserRegistrar registrar = new SignUpUserRegistrar(
                userStore,        // CheckEmailDuplicatePort
                passwordHasher,   // PasswordHashPort
                userIdGenerator,  // GenerateUserIdPort
                userStore         // SaveUserPort
        );
        return new SignUpHandler(
                verificationTicketHasher,  // VerificationTicketHashPort
                verificationTicketStore,   // ConsumeVerificationTicketPort
                registrar,
                tokenProvider,             // GenerateTokenPort
                tokenProvider,             // RefreshTokenHashPort
                refreshTokenStore          // SaveRefreshTokenHashPort
        );
    }

    // 발송 핸들러는 한 저장소가 포트 6개 중 5개를 겸한다
    protected SendEmailVerificationHandler newSendEmailVerificationHandler() {
        return new SendEmailVerificationHandler(
                emailVerificationStore,     // AcquireSendCooldownPort
                emailVerificationStore,     // ReleaseSendCooldownPort
                emailVerificationStore,     // CheckDailySendLimitPort
                userStore,                  // CheckEmailDuplicatePort
                verificationCodeGenerator,  // GenerateVerificationCodePort
                verificationCodeHasher,     // VerificationCodeHashPort
                emailVerificationStore,     // SaveVerificationCodePort
                emailVerificationStore,     // DeleteVerificationCodePort
                emailSender                 // SendEmailPort
        );
    }

    protected VerifyEmailCodeHandler newVerifyEmailCodeHandler() {
        return new VerifyEmailCodeHandler(
                emailVerificationStore,       // ConsumeVerificationAttemptPort
                verificationCodeHasher,       // VerificationCodeHashPort
                emailVerificationStore,       // DeleteVerificationCodePort
                verificationTicketGenerator,  // GenerateVerificationTicketPort
                verificationTicketStore,      // SaveVerificationTicketPort
                verificationTicketHasher      // VerificationTicketHashPort
        );
    }

    // 이메일 인증을 마친 상태를 만들고 원문 티켓을 돌려준다.
    // 회원가입은 이 티켓으로만 이메일을 얻으므로 가입 전에 반드시 필요하다
    protected String issueVerificationTicket(String email) {
        String ticket = "verification-ticket-" + email;
        verificationTicketStore.save(verificationTicketHasher.hash(ticket), email);
        return ticket;
    }

    // 세션이 보낸 참가자 결과를 메인이 반영한 모양을 만든다(ParticipantResultApplier) —
    // 기록 사본을 넣고 참가 상태를 끝내고 자리를 푼다. roomStatus가 있으면 방도 닫는다
    protected void applySessionResult(Long runningRoomId, UUID userId, RunningPlayerStatus finalStatus,
                                      RunningRecord record, RunningRoomStatus roomStatus) {
        RunningRoomId roomId = new RunningRoomId(runningRoomId);
        UserId user = new UserId(userId);
        RunningPlayerId playerId = runningStore.load(roomId, user).orElseThrow()
                .getRunningPlayerId().orElseThrow();
        LocalDateTime now = LocalDateTime.now();
        if (record != null) {
            runningRecordStore.create(record);
        }
        runningStore.writeResultStatus(playerId, finalStatus, now);
        runningStore.releaseSeat(roomId, user, playerId, now);
        if (roomStatus != null) {
            runningStore.closeIfOpen(roomId, roomStatus, now, now);
        }
    }

    // 조각 하나 · 구간 splitCount개의 기록 사본 — 고도는 재지 못했다(단말이 고도를 주지 않는 경우)
    protected static RunningRecord northwardRecord(Long runningRoomId, UUID userId, LocalDateTime startAt,
                                                   int splitCount) {
        List<RoutePoint> boundaries = new ArrayList<>(splitCount + 1);
        for (int i = 0; i <= splitCount; i++) {
            boundaries.add(new RoutePoint(
                    RECORD_START_LATITUDE + i * RECORD_SPLIT_DISTANCE / METERS_PER_DEGREE, RECORD_LONGITUDE));
        }
        List<SplitDraft> splits = new ArrayList<>(splitCount);
        int splitPace = RECORD_SPLIT_SECONDS * 1_000 / RECORD_SPLIT_DISTANCE;
        for (int i = 0; i < splitCount; i++) {
            splits.add(SplitDraft.create(i + 1, 1, splitPace, RECORD_SPLIT_DISTANCE, RECORD_SPLIT_SECONDS,
                    i, i + 1,
                    startAt.plusSeconds((long) i * RECORD_SPLIT_SECONDS),
                    startAt.plusSeconds((long) (i + 1) * RECORD_SPLIT_SECONDS),
                    1, RECORD_CADENCE, null));
        }
        int duration = splitCount * RECORD_SPLIT_SECONDS;
        return RunningRecord.finish()
                .runningRoomId(runningRoomId)
                .userId(userId)
                .avgPace(splitPace)
                .totalDistance(splitCount * RECORD_SPLIT_DISTANCE)
                .totalDuration(duration)
                .totalCalories(splitCount)
                .avgCadence(RECORD_CADENCE)
                .gpsTrackKey("gps-tracks/" + runningRoomId + "-" + userId + ".json")
                .segments(List.of(new SegmentDraft(1, PolylineEncoder.encodePoints(boundaries))))
                .startAt(startAt)
                .endAt(startAt.plusSeconds(duration))
                .weatherCode(0)
                .temperature(new BigDecimal("15.0"))
                .splits(splits)
                .build();
    }
}
