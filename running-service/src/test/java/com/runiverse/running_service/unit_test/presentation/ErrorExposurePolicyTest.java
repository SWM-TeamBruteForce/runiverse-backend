package com.runiverse.running_service.unit_test.presentation;

import com.runiverse.running_service.application.common.exception.AuthErrorCode;
import com.runiverse.running_service.application.common.exception.InviteErrorCode;
import com.runiverse.running_service.application.common.exception.MatchErrorCode;
import com.runiverse.running_service.application.common.exception.PushCampaignErrorCode;
import com.runiverse.running_service.application.common.exception.RecordCardErrorCode;
import com.runiverse.running_service.application.common.exception.RoomChatErrorCode;
import com.runiverse.running_service.application.common.exception.RunningErrorCode;
import com.runiverse.running_service.application.common.exception.UserErrorCode;
import com.runiverse.running_service.presentation.common.exception.CommonErrorCode;
import com.runiverse.running_service.presentation.common.exception.ErrorExposurePolicy;
import com.runiverse.running_service.presentation.common.exception.SecurityErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("에러 노출 정책 단위 테스트")
public class ErrorExposurePolicyTest {

    @ParameterizedTest
    @EnumSource(value = AuthErrorCode.class, names = {
            "EMAIL_VERIFICATION_COOLDOWN",
            "EMAIL_VERIFICATION_DAILY_LIMIT_EXCEEDED",
            "EMAIL_VERIFICATION_NOT_FOUND",
            "INVALID_VERIFICATION_CODE",
            "TOO_MANY_VERIFICATION_ATTEMPTS",
            "EMAIL_NOT_VERIFIED",
            "EMAIL_SEND_FAILED"
    })
    @DisplayName("이메일 인증 관련 에러는 400이 아니어도 그대로 노출한다")
    void emailVerificationErrorsAreExposed(AuthErrorCode errorCode) {
        // 사용자가 다음에 뭘 해야 하는지 알아야 하는 에러들이라 메시지를 가리면 안 된다
        assertThat(ErrorExposurePolicy.isExposed(HttpStatus.TOO_MANY_REQUESTS, errorCode.getCode())).isTrue();
    }

    @Test
    @DisplayName("소셜 로그인 제공자 장애는 503 그대로 노출한다")
    void oauthProviderUnavailableIsExposed() {
        // 가려지면 500으로 바뀌어 클라가 "잠시 후 다시"와 서버 오류를 구분할 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.SERVICE_UNAVAILABLE, AuthErrorCode.OAUTH_PROVIDER_UNAVAILABLE.getCode())).isTrue();
    }

    @Test
    @DisplayName("세션이 맡은 방의 나가기 거절은 409 그대로 노출한다")
    void matchLeaveUnavailableIsExposed() {
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.CONFLICT, MatchErrorCode.MATCH_LEAVE_UNAVAILABLE.getCode())).isTrue();
    }

    @Test
    @DisplayName("탈퇴 처리 중은 403 그대로 노출한다 — 앱이 로그인 화면에서 안내한다")
    void accountDeletionInProgressIsExposed() {
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.FORBIDDEN, UserErrorCode.ACCOUNT_DELETION_IN_PROGRESS.getCode())).isTrue();
    }

    @Test
    @DisplayName("탈퇴 중 일시 장애는 503 그대로 노출한다")
    void accountDeletionUnavailableIsExposed() {
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.SERVICE_UNAVAILABLE, UserErrorCode.ACCOUNT_DELETION_UNAVAILABLE.getCode())).isTrue();
    }

    @Test
    @DisplayName("본인이 아닌 요청 거부는 403 그대로 노출한다")
    void accessDeniedIsExposed() {
        // 노출 목록에서 빠지면 아무 경고 없이 500으로 바뀌어 클라가 원인을 알 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.FORBIDDEN, SecurityErrorCode.ACCESS_DENIED.getCode())).isTrue();
    }

    @Test
    @DisplayName("앱 업데이트 필요는 403 그대로 노출한다")
    void appUpdateRequiredIsExposed() {
        // 가려지면 500으로 바뀌어 클라가 업데이트 화면으로 보내지 못한다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.FORBIDDEN, CommonErrorCode.APP_UPDATE_REQUIRED.getCode())).isTrue();
    }

    @Test
    @DisplayName("관리자 키 거절은 401 그대로 노출한다")
    void invalidAdminKeyIsExposed() {
        // 가려지면 500으로 바뀌어 운영자가 키를 잘못 넣었는지 서버 오류인지 가를 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.UNAUTHORIZED, CommonErrorCode.INVALID_ADMIN_KEY.getCode())).isTrue();
    }

    @Test
    @DisplayName("이미 보낸 푸시 캠페인은 409 그대로 노출한다")
    void pushCampaignAlreadySentIsExposed() {
        // 가려지면 운영자가 이미 보낸 것인지 서버 오류인지 가를 수 없다 — 서버 오류로 보고 다시 되돌려 두 번 보낼 수 있다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.CONFLICT, PushCampaignErrorCode.PUSH_CAMPAIGN_ALREADY_SENT.getCode())).isTrue();
    }

    @Test
    @DisplayName("방 참가자가 아닌 조회 거부는 403 그대로 노출한다")
    void notRoomPlayerIsExposed() {
        // 6-1이 REST로 던지는 코드다 — 목록에서 빠지면 500으로 바뀌어 클라가 권한 문제인지 알 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.FORBIDDEN,
                RunningErrorCode.NOT_ROOM_PLAYER.getCode())).isTrue();
    }

    @Test
    @DisplayName("진행 중인 러닝 충돌은 409 그대로 노출한다")
    void alreadyRunningIsExposed() {
        // 노출 목록에서 빠지면 500으로 바뀌어, 클라가 "이미 뛰고 있음"을 알 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.CONFLICT,
                RunningErrorCode.RUNNING_ALREADY_IN_PROGRESS.getCode())).isTrue();
    }

    @Test
    @DisplayName("초대 방 시작 시각 범위 밖은 409 그대로 노출한다")
    void inviteStartAtOutOfRangeIsExposed() {
        // 노출 목록에서 빠지면 500으로 바뀌어, 클라가 시각을 다시 고르게 할 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.CONFLICT,
                InviteErrorCode.INVITE_START_AT_OUT_OF_RANGE.getCode())).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = InviteErrorCode.class, names = {
            "RUNNING_INVITATION_CLOSED",
            "NOT_FRIEND",
            "INVITEE_ALREADY_IN_ROOM",
            "INVITEE_IN_MATCHING",
            "INVITEE_RUNNING",
            "INVITE_COUNT_EXCEEDED",
            "RUNNING_INVITATION_NOT_PENDING",
            "RUNNING_ROOM_FULL"
    })
    @DisplayName("초대·수락·거절 거부는 409 그대로 노출한다")
    void invitationConflictsAreExposed(InviteErrorCode errorCode) {
        // 가려지면 500으로 바뀌어, 클라가 다시 고르게 할지·버튼을 다시 그릴지 가를 수 없다
        assertThat(ErrorExposurePolicy.isExposed(HttpStatus.CONFLICT, errorCode.getCode())).isTrue();
    }

    @Test
    @DisplayName("러닝이 시작돼 닫힌 채팅은 409 그대로 노출한다")
    void chatClosedIsExposed() {
        // 가려지면 500으로 바뀌어, 클라가 채팅 입력을 닫을지 가를 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.CONFLICT,
                RoomChatErrorCode.ROOM_CHAT_CLOSED.getCode())).isTrue();
    }

    @Test
    @DisplayName("러닝 결과 반영 불가는 노출 목록에 넣지 않는다")
    void runningResultNotApplicableIsNotExposed() {
        // Kafka 결과 반영 전용이라 HTTP로 나갈 길이 없다 — 나가더라도 서버 사정이라 500으로 가린다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.INTERNAL_SERVER_ERROR,
                RunningErrorCode.RUNNING_RESULT_NOT_APPLICABLE.getCode())).isFalse();
    }

    @Test
    @DisplayName("방 스트림 구독 실패는 노출 목록에 넣지 않는다")
    void matchStreamUnavailableIsNotExposed() {
        // 스트림 컨트롤러가 본문 없이 503으로 직접 답한다 — 이 정책을 타는 경로가 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.SERVICE_UNAVAILABLE,
                MatchErrorCode.MATCH_STREAM_UNAVAILABLE.getCode())).isFalse();
    }

    @Test
    @DisplayName("이미 카드가 있는 기록은 409 그대로 노출한다")
    void recordCardAlreadyExistsIsExposed() {
        // 가려지면 500으로 바뀌어, 클라가 작성 화면을 닫고 카드로 보낼지 가를 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.CONFLICT,
                RecordCardErrorCode.RECORD_CARD_ALREADY_EXISTS.getCode())).isTrue();
    }

    @Test
    @DisplayName("처리 중인 확정과 부딪힌 기록 카드 확정은 409 그대로 노출한다")
    void recordCardDraftInProgressIsExposed() {
        // 가려지면 500으로 바뀌어, 클라가 잠시 뒤 다시 부를지 가를 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.CONFLICT,
                RecordCardErrorCode.RECORD_CARD_DRAFT_IN_PROGRESS.getCode())).isTrue();
    }

    @Test
    @DisplayName("수정 초안 뒤에 카드가 바뀐 기록 카드 수정 확정은 409 그대로 노출한다")
    void recordCardChangedIsExposed() {
        // 가려지면 500으로 바뀌어, 앱이 다시 불러와 수정하라고 안내할 수 없다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.CONFLICT,
                RecordCardErrorCode.RECORD_CARD_CHANGED.getCode())).isTrue();
    }

    @Test
    @DisplayName("온보딩 미완료는 409 그대로 노출한다")
    void onboardingNotCompletedIsExposed() {
        // 러닝 시작·닉네임 변경이 공통으로 쓰는 코드 — 클라가 온보딩 화면으로 보내야 한다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.CONFLICT,
                UserErrorCode.ONBOARDING_NOT_COMPLETED.getCode())).isTrue();
    }

    @Test
    @DisplayName("받지 않는 메서드는 405 그대로 노출한다")
    void methodNotAllowedIsExposed() {
        // 노출 목록에서 빠지면 클라 잘못이 500 서버 오류로 바뀐다
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.METHOD_NOT_ALLOWED, CommonErrorCode.METHOD_NOT_ALLOWED.getCode())).isTrue();
    }

    @Test
    @DisplayName("받지 않는 본문 형식은 415 그대로 노출한다")
    void unsupportedMediaTypeIsExposed() {
        assertThat(ErrorExposurePolicy.isExposed(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE, CommonErrorCode.UNSUPPORTED_MEDIA_TYPE.getCode())).isTrue();
    }

    @Test
    @DisplayName("400 응답은 코드와 상관없이 노출한다")
    void badRequestIsAlwaysExposed() {
        // when & then
        assertThat(ErrorExposurePolicy.isExposed(HttpStatus.BAD_REQUEST, "ANY_UNKNOWN_CODE")).isTrue();
    }

    @Test
    @DisplayName("허용 목록에 없는 5xx 에러는 노출하지 않는다")
    void unknownServerErrorIsNotExposed() {
        // 내부 사정이 그대로 나가면 안 된다
        assertThat(ErrorExposurePolicy.isExposed(HttpStatus.INTERNAL_SERVER_ERROR, "SOME_INTERNAL_CODE")).isFalse();
    }

    @Test
    @DisplayName("가려진 응답은 항상 같은 500 메시지를 쓴다")
    void maskedResponseIsGeneric() {
        // when & then
        assertThat(ErrorExposurePolicy.masked().code()).isEqualTo("INTERNAL_SERVER_ERROR");
    }
}
