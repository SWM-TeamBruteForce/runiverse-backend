package com.runiverse.running_service.presentation.common.exception;

import com.runiverse.running_service.application.common.exception.AuthErrorCode;
import com.runiverse.running_service.application.common.exception.BusinessException;
import com.runiverse.running_service.application.common.exception.ErrorCode;
import com.runiverse.running_service.application.common.exception.InviteErrorCode;
import com.runiverse.running_service.application.common.exception.MatchErrorCode;
import com.runiverse.running_service.application.common.exception.NotificationErrorCode;
import com.runiverse.running_service.application.common.exception.PushCampaignErrorCode;
import com.runiverse.running_service.application.common.exception.RecordCardErrorCode;
import com.runiverse.running_service.application.common.exception.RelationshipErrorCode;
import com.runiverse.running_service.application.common.exception.ResourceErrorCode;
import com.runiverse.running_service.application.common.exception.RoomChatErrorCode;
import com.runiverse.running_service.application.common.exception.RunningErrorCode;
import com.runiverse.running_service.application.common.exception.UserErrorCode;
import com.runiverse.running_service.application.match.exception.MatchCooldownException;
import com.runiverse.running_service.observability.logging.LogTag;
import com.runiverse.running_service.observability.metrics.HttpRequestMetricsFilter;
import com.runiverse.running_service.presentation.common.response.CooldownErrorResponse;
import com.runiverse.running_service.presentation.common.response.ErrorResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.List;
import java.util.stream.Collectors;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    // 유스케이스 예외
    // 문구는 예외에서 꺼낸다 — 운영값으로 문구를 만드는 예외가 있다. 그 외에는 ErrorCode의 문구와 같다
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorResponse> handleBusinessException(BusinessException e, HttpServletRequest request) {
        ErrorCode errorCode = e.getErrorCode();
        log.warn("업무 예외: {} - {}", errorCode.getCode(), e.getMessage());
        markReason(request, errorCode.getCode());
        return respond(toStatus(errorCode), errorCode.getCode(), e.getMessage());
    }

    // 도메인 검증 예외
    // 여기까지 왔다면 Request DTO·경로 변수 검증이나 유스케이스가 걸러야 할 입력을 놓친 것이라 ERROR로 남긴다
    @ExceptionHandler(com.runiverse.running_service.domain.common.exception.BusinessException.class)
    public ResponseEntity<ErrorResponse> handleDomainException(
            com.runiverse.running_service.domain.common.exception.BusinessException e,
            HttpServletRequest request
    ) {
        log.error("{} 도메인 검증 실패 - code={}", LogTag.of(request), e.getErrorCode().getCode(), e);
        markReason(request, e.getErrorCode().getCode());
        return respond(
                HttpStatus.INTERNAL_SERVER_ERROR,
                e.getErrorCode().getCode(),
                e.getErrorCode().getMessage()
        );
    }

    // @Valid 검증 실패
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidationException(
            MethodArgumentNotValidException e,
            HttpServletRequest request
    ) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getDefaultMessage)
                .collect(Collectors.joining(" "));
        // 입력값에는 개인정보가 섞일 수 있어 필드 이름만 남긴다
        List<String> fields = e.getBindingResult().getFieldErrors().stream()
                .map(FieldError::getField)
                .distinct()
                .toList();
        log.info("{} 요청 검증 실패 - fields={}", LogTag.of(request), fields);
        markReason(request, CommonErrorCode.INVALID_REQUEST.getCode());
        return respond(
                HttpStatus.BAD_REQUEST,
                CommonErrorCode.INVALID_REQUEST.getCode(),
                message.isBlank() ? CommonErrorCode.INVALID_REQUEST.getMessage() : message
        );
    }

    // 메서드 인자에 직접 붙인 제약 위반 (예: 경로 변수의 @Min)
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ErrorResponse> handleMethodValidationException(
            HandlerMethodValidationException e,
            HttpServletRequest request
    ) {
        String message = e.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream())
                .map(MessageSourceResolvable::getDefaultMessage)
                .collect(Collectors.joining(" "));
        // 입력값에는 개인정보가 섞일 수 있어 인자 이름만 남긴다
        List<String> params = e.getParameterValidationResults().stream()
                .map(result -> result.getMethodParameter().getParameterName())
                .distinct()
                .toList();
        log.info("{} 요청 검증 실패 - params={}", LogTag.of(request), params);
        markReason(request, CommonErrorCode.INVALID_REQUEST.getCode());
        return respond(
                HttpStatus.BAD_REQUEST,
                CommonErrorCode.INVALID_REQUEST.getCode(),
                message.isBlank() ? CommonErrorCode.INVALID_REQUEST.getMessage() : message
        );
    }

    // JSON 문법 오류 등 본문 자체를 읽지 못한 경우
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleMessageNotReadable(
            HttpMessageNotReadableException e,
            HttpServletRequest request
    ) {
        // 예외 메시지에는 잘못 보낸 입력값이 그대로 들어가 원인 예외의 종류만 남긴다
        log.info("{} 요청 본문 파싱 실패 - cause={}",
                LogTag.of(request), e.getMostSpecificCause().getClass().getSimpleName());
        markReason(request, CommonErrorCode.MALFORMED_REQUEST_BODY.getCode());
        return respond(
                HttpStatus.BAD_REQUEST,
                CommonErrorCode.MALFORMED_REQUEST_BODY.getCode(),
                CommonErrorCode.MALFORMED_REQUEST_BODY.getMessage()
        );
    }

    // 매핑된 컨트롤러가 없는 경로 — 정적 리소스 핸들러까지 내려갔다가 여기로 온다
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResourceFound(
            NoResourceFoundException e,
            HttpServletRequest request
    ) {
        log.info("{} 경로 매칭 실패 - method={}, path={}",
                LogTag.of(request), request.getMethod(), request.getRequestURI());
        markReason(request, ResourceErrorCode.NOT_FOUND.getCode());
        return respond(
                HttpStatus.NOT_FOUND,
                ResourceErrorCode.NOT_FOUND.getCode(),
                ResourceErrorCode.NOT_FOUND.getMessage()
        );
    }

    // 경로는 있지만 그 메서드를 받지 않는 경우 — 받는 메서드를 Allow 헤더로 알린다
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException e,
            HttpServletRequest request
    ) {
        log.info("{} 지원하지 않는 메서드 - method={}, path={}",
                LogTag.of(request), request.getMethod(), request.getRequestURI());
        markReason(request, CommonErrorCode.METHOD_NOT_ALLOWED.getCode());
        return respond(
                HttpStatus.METHOD_NOT_ALLOWED,
                CommonErrorCode.METHOD_NOT_ALLOWED.getCode(),
                CommonErrorCode.METHOD_NOT_ALLOWED.getMessage(),
                e.getHeaders()
        );
    }

    // 본문의 Content-Type을 받지 않는 경우 (Content-Type 없이 JSON 본문을 보낸 경우 포함)
    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException e,
            HttpServletRequest request
    ) {
        log.info("{} 지원하지 않는 본문 형식 - method={}, path={}, contentType={}",
                LogTag.of(request), request.getMethod(), request.getRequestURI(), request.getContentType());
        markReason(request, CommonErrorCode.UNSUPPORTED_MEDIA_TYPE.getCode());
        return respond(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                CommonErrorCode.UNSUPPORTED_MEDIA_TYPE.getCode(),
                CommonErrorCode.UNSUPPORTED_MEDIA_TYPE.getMessage()
        );
    }

    // 응답을 더 쓸 수 없게 된 요청 — 대개 앱이 매칭 SSE를 닫은 뒤의 쓰기 실패다.
    // null을 돌려줘야 끊긴 응답에 상태·본문을 쓰지 않는다(void는 본문 변환 경로를 탄다)
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public ResponseEntity<Void> handleAsyncRequestNotUsable(
            AsyncRequestNotUsableException e,
            HttpServletRequest request
    ) {
        log.info("{} 응답 건너뜀: 응답 사용 불가 - method={}, path={}",
                LogTag.of(request), request.getMethod(), request.getRequestURI());
        return null;
    }

    // 예상 못한 예외
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpectedException(Exception e, HttpServletRequest request) {
        log.error("{} 처리하지 못한 예외", LogTag.of(request), e);
        markReason(request, CommonErrorCode.INTERNAL_SERVER_ERROR.getCode());
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new ErrorResponse(
                        CommonErrorCode.INTERNAL_SERVER_ERROR.getCode(),
                        CommonErrorCode.INTERNAL_SERVER_ERROR.getMessage()
                ));
    }

    // 경로 변수 타입 변환 실패 (예: userId가 UUID가 아님)
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException e,
            HttpServletRequest request
    ) {
        log.info("{} 경로 변수 변환 실패 - param={}", LogTag.of(request), e.getName());
        markReason(request, CommonErrorCode.INVALID_REQUEST.getCode());
        return respond(
                HttpStatus.BAD_REQUEST,
                CommonErrorCode.INVALID_REQUEST.getCode(),
                CommonErrorCode.INVALID_REQUEST.getMessage()
        );
    }

    // BusinessException 핸들러보다 구체적이라 Spring이 이쪽을 고른다.
    // 노출 정책을 타지 않고 바로 내보내지만, 실수로 일반 경로를 타도 마스킹되지 않게
    // EXPOSED_CODES에도 등록해 둔다
    // 쿨다운
    @ExceptionHandler(MatchCooldownException.class)
    public ResponseEntity<CooldownErrorResponse> handleMatchCooldown(MatchCooldownException e,
                                                                     HttpServletRequest request) {
        ErrorCode errorCode = e.getErrorCode();
        log.warn("업무 예외: {} - {}", errorCode.getCode(), errorCode.getMessage());
        markReason(request, errorCode.getCode());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new CooldownErrorResponse(
                        errorCode.getCode(), errorCode.getMessage(), e.getCooldownUntil()));
    }

    // 노출 대상이 아닌 경우 전부 500으로 대체
    private ResponseEntity<ErrorResponse> respond(HttpStatus status, String code, String message) {
        return respond(status, code, message, HttpHeaders.EMPTY);
    }

    // 500으로 가릴 때는 원래 상태에 딸린 헤더도 버린다
    private ResponseEntity<ErrorResponse> respond(
            HttpStatus status,
            String code,
            String message,
            HttpHeaders headers
    ) {
        if (!ErrorExposurePolicy.isExposed(status, code)) {
            log.warn("비노출 대상이라 500으로 대체: {} {}", status.value(), code);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(ErrorExposurePolicy.masked());
        }
        return ResponseEntity.status(status).headers(headers).body(new ErrorResponse(code, message));
    }

    // ErrorCode가 sealed라 default 없이도 컴파일러가 누락을 잡는다
    private HttpStatus toStatus(ErrorCode errorCode) {
        return switch (errorCode) {
            case UserErrorCode code -> toStatus(code);
            case AuthErrorCode code -> toStatus(code);
            case RunningErrorCode code -> toStatus(code);
            case MatchErrorCode code -> toStatus(code);
            case RelationshipErrorCode code -> toStatus(code);
            case ResourceErrorCode code -> toStatus(code);
            case InviteErrorCode code -> toStatus(code);
            case NotificationErrorCode code -> toStatus(code);
            case RoomChatErrorCode code -> toStatus(code);
            case RecordCardErrorCode code -> toStatus(code);
            case PushCampaignErrorCode code -> toStatus(code);
        };
    }

    private HttpStatus toStatus(UserErrorCode code) {
        return switch (code) {
            case PROFILE_IMAGE_NOT_UPLOADED,
                 INVALID_PROFILE_IMAGE,
                 BACKGROUND_IMAGE_NOT_UPLOADED,
                 INVALID_BACKGROUND_IMAGE -> HttpStatus.BAD_REQUEST;
            case INVALID_CURRENT_PASSWORD -> HttpStatus.UNAUTHORIZED;
            case ALREADY_ONBOARDED,
                 ONBOARDING_NOT_COMPLETED,
                 NICKNAME_ALREADY_EXISTS,
                 PASSWORD_NOT_SET -> HttpStatus.CONFLICT;
            case ACCOUNT_DELETION_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            case ACCOUNT_DELETION_IN_PROGRESS -> HttpStatus.FORBIDDEN;
            // Kafka 처리에서만 난다 — REST로 올 일이 없어 내부 오류로 둔다
            case ACCOUNT_CLEANUP_NOT_APPLICABLE -> HttpStatus.INTERNAL_SERVER_ERROR;
            // 계정 존재 여부를 숨기려고 노출하지 않는다 — ErrorExposurePolicy에서도 제외돼 500으로 응답한다
            case USER_NOT_FOUND -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private HttpStatus toStatus(ResourceErrorCode code) {
        return switch (code) {
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
        };
    }

    private HttpStatus toStatus(AuthErrorCode code) {
        return switch (code) {
            case EMAIL_ALREADY_EXISTS -> HttpStatus.CONFLICT;
            case INVALID_CREDENTIALS,
                 INVALID_REFRESH_TOKEN,
                 OAUTH_LOGIN_FAILED -> HttpStatus.UNAUTHORIZED;
            case OAUTH_EMAIL_NOT_PROVIDED,
                 EMAIL_NOT_VERIFIED -> HttpStatus.FORBIDDEN;
            case UNSUPPORTED_PROVIDER,
                 EMAIL_VERIFICATION_NOT_FOUND,
                 INVALID_VERIFICATION_CODE -> HttpStatus.BAD_REQUEST;
            case EMAIL_VERIFICATION_COOLDOWN,
                 EMAIL_VERIFICATION_DAILY_LIMIT_EXCEEDED,
                 TOO_MANY_VERIFICATION_ATTEMPTS -> HttpStatus.TOO_MANY_REQUESTS;
            case OAUTH_PROVIDER_UNAVAILABLE,
                 EMAIL_SEND_FAILED -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }

    private HttpStatus toStatus(RunningErrorCode code) {
        return switch (code) {
            // 한 플레이어 = 최대 한 방 — 진행 중인 신청이 있으면 새로 못 연다
            case RUNNING_ALREADY_IN_PROGRESS -> HttpStatus.CONFLICT;
            // NOT_ROOM_PLAYER는 러닝 결과·구간별 결과 조회가 REST로도 던진다 — 403이 실제로 나간다.
            // 나머지 둘은 아직 WS 전용이라 이 경로로 나갈 일이 없다 — 스위치를 비워둘 수 없어 의미에 맞는 상태만 적어둔다
            case ROOM_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case NOT_ROOM_PLAYER -> HttpStatus.FORBIDDEN;
            case INVALID_ROOM_STATE -> HttpStatus.CONFLICT;
            case RUNNING_SESSION_UNAVAILABLE,
                 RUNNING_TRACK_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
            // WS 전용이라 이 경로로 나갈 일이 없다 — 검증 실패 계열이라 400에 둔다
            case PAUSE_SEGMENT_DECREASED -> HttpStatus.BAD_REQUEST;
            // Kafka 결과 반영 전용이라 이 경로로 나갈 일이 없다 — 나가더라도 서버 사정이라 500으로 가린다(노출 목록에 넣지 않는다)
            case RUNNING_RESULT_NOT_APPLICABLE -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    private HttpStatus toStatus(MatchErrorCode code) {
        return switch (code) {
            case INVALID_MATCH_OPTION -> HttpStatus.BAD_REQUEST;
            case MATCH_ALREADY_IN_PROGRESS,
                 MATCH_COOLDOWN,
                 MATCH_SLOT_CLOSED,
                 MATCH_ALREADY_STARTED,
                 MATCH_LEAVE_UNAVAILABLE -> HttpStatus.CONFLICT;
            // 스트림 연결 전용이라 컨트롤러가 본문 없이 직접 답한다 — 이 경로로 나갈 일이 없다
            case MATCH_STREAM_UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
    }

    private HttpStatus toStatus(RelationshipErrorCode code) {
        return switch (code) {
            case CANNOT_FRIEND_SELF,
                 INVALID_FRIEND_CURSOR,
                 INVALID_USER_SEARCH_CURSOR -> HttpStatus.BAD_REQUEST;
            case FRIEND_REQUEST_ALREADY_EXISTS -> HttpStatus.CONFLICT;
        };
    }

    private HttpStatus toStatus(InviteErrorCode code) {
        return switch (code) {
            case INVALID_INVITE_OPTION -> HttpStatus.BAD_REQUEST;
            case INVITE_START_AT_OUT_OF_RANGE,
                 RUNNING_INVITATION_CLOSED,
                 NOT_FRIEND,
                 INVITEE_ALREADY_IN_ROOM,
                 INVITEE_IN_MATCHING,
                 INVITEE_RUNNING,
                 INVITE_COUNT_EXCEEDED,
                 RUNNING_INVITATION_NOT_PENDING,
                 RUNNING_ROOM_FULL -> HttpStatus.CONFLICT;
        };
    }

    private HttpStatus toStatus(NotificationErrorCode code) {
        return switch (code) {
            case INVALID_NOTIFICATION_CURSOR -> HttpStatus.BAD_REQUEST;
        };
    }

    private HttpStatus toStatus(RoomChatErrorCode code) {
        return switch (code) {
            // 러닝이 시작됐다 — 요청이 틀린 게 아니라 방 상태와 부딪힌 것이다
            case ROOM_CHAT_CLOSED -> HttpStatus.CONFLICT;
            case INVALID_ROOM_CHAT_CURSOR -> HttpStatus.BAD_REQUEST;
        };
    }

    private HttpStatus toStatus(RecordCardErrorCode code) {
        return switch (code) {
            case RECORD_CARD_IMAGE_TOO_LARGE,
                 RECORD_CARD_THUMBNAIL_TOO_LARGE,
                 RECORD_CARD_THUMBNAIL_OUT_OF_RANGE,
                 RECORD_CARD_IMAGE_NOT_UPLOADED,
                 INVALID_RECORD_CARD_IMAGE,
                 INVALID_RECORD_CARD_CURSOR -> HttpStatus.BAD_REQUEST;
            // 기록과 카드는 1:1이다 — 다른 요청이 먼저 만들었다
            case RECORD_CARD_ALREADY_EXISTS,
                 // 요청이 틀린 게 아니라 처리 중인 다른 확정과 부딪혔다
                 RECORD_CARD_DRAFT_IN_PROGRESS,
                 // 수정 초안 뒤에 카드가 다른 수정으로 바뀌었다
                 RECORD_CARD_CHANGED -> HttpStatus.CONFLICT;
        };
    }

    private HttpStatus toStatus(PushCampaignErrorCode code) {
        return switch (code) {
            case PUSH_CAMPAIGN_ALREADY_SENT -> HttpStatus.CONFLICT;
        };
    }

    // 메트릭의 실패 원인 — 응답에서 500으로 숨기는 코드도 실제 코드를 남긴다
    private void markReason(HttpServletRequest request, String code) {
        request.setAttribute(HttpRequestMetricsFilter.REASON, code);
    }
}
