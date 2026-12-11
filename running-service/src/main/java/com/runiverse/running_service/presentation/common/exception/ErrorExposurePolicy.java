package com.runiverse.running_service.presentation.common.exception;

import com.runiverse.running_service.application.common.exception.AuthErrorCode;
import com.runiverse.running_service.application.common.exception.InviteErrorCode;
import com.runiverse.running_service.application.common.exception.MatchErrorCode;
import com.runiverse.running_service.application.common.exception.PushCampaignErrorCode;
import com.runiverse.running_service.application.common.exception.RecordCardErrorCode;
import com.runiverse.running_service.application.common.exception.RelationshipErrorCode;
import com.runiverse.running_service.application.common.exception.ResourceErrorCode;
import com.runiverse.running_service.application.common.exception.RoomChatErrorCode;
import com.runiverse.running_service.application.common.exception.RunningErrorCode;
import com.runiverse.running_service.application.common.exception.UserErrorCode;
import com.runiverse.running_service.presentation.common.response.ErrorResponse;
import org.springframework.http.HttpStatus;

import java.util.Set;

// 그대로 노출하는 에러 코드 추가
public final class ErrorExposurePolicy {

    private static final Set<String> EXPOSED_CODES = Set.of(
            AuthErrorCode.EMAIL_ALREADY_EXISTS.getCode(),
            UserErrorCode.NICKNAME_ALREADY_EXISTS.getCode(),
            UserErrorCode.INVALID_CURRENT_PASSWORD.getCode(),
            UserErrorCode.PASSWORD_NOT_SET.getCode(),
            UserErrorCode.ALREADY_ONBOARDED.getCode(),
            UserErrorCode.ONBOARDING_NOT_COMPLETED.getCode(),
            UserErrorCode.PROFILE_IMAGE_NOT_UPLOADED.getCode(),
            ResourceErrorCode.NOT_FOUND.getCode(),
            CommonErrorCode.METHOD_NOT_ALLOWED.getCode(),
            CommonErrorCode.UNSUPPORTED_MEDIA_TYPE.getCode(),
            CommonErrorCode.APP_UPDATE_REQUIRED.getCode(),
            CommonErrorCode.INVALID_ADMIN_KEY.getCode(),
            UserErrorCode.INVALID_PROFILE_IMAGE.getCode(),
            UserErrorCode.ACCOUNT_DELETION_UNAVAILABLE.getCode(),
            UserErrorCode.ACCOUNT_DELETION_IN_PROGRESS.getCode(),
            AuthErrorCode.INVALID_CREDENTIALS.getCode(),
            AuthErrorCode.OAUTH_LOGIN_FAILED.getCode(),
            AuthErrorCode.OAUTH_PROVIDER_UNAVAILABLE.getCode(),
            AuthErrorCode.OAUTH_EMAIL_NOT_PROVIDED.getCode(),
            AuthErrorCode.UNSUPPORTED_PROVIDER.getCode(),
            AuthErrorCode.INVALID_REFRESH_TOKEN.getCode(),
            SecurityErrorCode.TOKEN_EXPIRED.getCode(),
            SecurityErrorCode.TOKEN_BLOCKED.getCode(),
            SecurityErrorCode.INVALID_TOKEN.getCode(),
            SecurityErrorCode.AUTHENTICATION_REQUIRED.getCode(),
            SecurityErrorCode.ACCESS_DENIED.getCode(),
            // 이메일 인증 관련한 에러는 그대로 보낸다.
            AuthErrorCode.EMAIL_VERIFICATION_COOLDOWN.getCode(),
            AuthErrorCode.EMAIL_VERIFICATION_DAILY_LIMIT_EXCEEDED.getCode(),
            AuthErrorCode.EMAIL_VERIFICATION_NOT_FOUND.getCode(),
            AuthErrorCode.INVALID_VERIFICATION_CODE.getCode(),
            AuthErrorCode.TOO_MANY_VERIFICATION_ATTEMPTS.getCode(),
            AuthErrorCode.EMAIL_NOT_VERIFIED.getCode(),
            AuthErrorCode.EMAIL_SEND_FAILED.getCode(),
            RunningErrorCode.RUNNING_ALREADY_IN_PROGRESS.getCode(),
            // 러닝 결과 조회가 이 코드를 REST로 던진다 — 방 참가자가 아니면 403으로 그대로 나간다
            RunningErrorCode.NOT_ROOM_PLAYER.getCode(),
            // ROOM_NOT_FOUND·INVALID_ROOM_STATE는 아직 WS ERROR 메시지로만 나간다.
            // 결과 조회의 404는 ResourceErrorCode.NOT_FOUND를 쓴다
            MatchErrorCode.MATCH_ALREADY_IN_PROGRESS.getCode(),
            MatchErrorCode.MATCH_COOLDOWN.getCode(),
            MatchErrorCode.MATCH_SLOT_CLOSED.getCode(),
            MatchErrorCode.MATCH_ALREADY_STARTED.getCode(),
            // 세션이 맡은 방의 나가기 거절 — 가려지면 앱이 일시 오류로 보고 다시 누르게 한다
            MatchErrorCode.MATCH_LEAVE_UNAVAILABLE.getCode(),
            // 이미 요청했거나 이미 친구다 — 409로 그대로 보내 앱이 버튼 상태를 다시 그리게 한다
            RelationshipErrorCode.FRIEND_REQUEST_ALREADY_EXISTS.getCode(),
            // 409를 그대로 보내 앱이 시각을 다시 고르게 한다
            InviteErrorCode.INVITE_START_AT_OUT_OF_RANGE.getCode(),
            // 초대·수락·거절 거부 — 가려지면 앱이 다시 고르게 할지·버튼을 다시 그릴지 가를 수 없다
            InviteErrorCode.RUNNING_INVITATION_CLOSED.getCode(),
            InviteErrorCode.NOT_FRIEND.getCode(),
            InviteErrorCode.INVITEE_ALREADY_IN_ROOM.getCode(),
            InviteErrorCode.INVITEE_IN_MATCHING.getCode(),
            InviteErrorCode.INVITEE_RUNNING.getCode(),
            InviteErrorCode.INVITE_COUNT_EXCEEDED.getCode(),
            InviteErrorCode.RUNNING_INVITATION_NOT_PENDING.getCode(),
            InviteErrorCode.RUNNING_ROOM_FULL.getCode(),
            // 러닝이 시작돼 채팅이 닫혔다 — 가려지면 앱이 채팅 입력을 닫을지 가를 수 없다
            RoomChatErrorCode.ROOM_CHAT_CLOSED.getCode(),
            // 이 기록에 카드가 이미 있다 — 가려지면 앱이 작성 화면을 닫고 카드로 보낼지 가를 수 없다
            RecordCardErrorCode.RECORD_CARD_ALREADY_EXISTS.getCode(),
            // 처리 중인 확정과 부딪혔다 — 가려지면 앱이 다시 부를지 가를 수 없다
            RecordCardErrorCode.RECORD_CARD_DRAFT_IN_PROGRESS.getCode(),
            // 수정 초안 뒤에 카드가 바뀌었다 — 가려지면 앱이 다시 불러와 수정하라고 안내할 수 없다
            RecordCardErrorCode.RECORD_CARD_CHANGED.getCode(),
            // 가려지면 운영자가 이미 보낸 것인지 서버 오류인지 가를 수 없다
            PushCampaignErrorCode.PUSH_CAMPAIGN_ALREADY_SENT.getCode()
    );

    private ErrorExposurePolicy() {
    } // 다른 곳에서 사용하지 못하도록

    // 400 에러나 내가 노출을 허용한 에러에 경우를 검증하는 메서드
    public static boolean isExposed(HttpStatus status, String code) {
        return status == HttpStatus.BAD_REQUEST || EXPOSED_CODES.contains(code);
    }

    // 그냥 평범한 에러는 모두 500서버 에러로 넘길 예정
    public static ErrorResponse masked() {
        return new ErrorResponse(
                CommonErrorCode.INTERNAL_SERVER_ERROR.getCode(),
                CommonErrorCode.INTERNAL_SERVER_ERROR.getMessage()
        );
    }
}
