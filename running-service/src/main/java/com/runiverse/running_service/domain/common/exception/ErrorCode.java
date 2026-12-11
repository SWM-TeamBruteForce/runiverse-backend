package com.runiverse.running_service.domain.common.exception;

public sealed interface ErrorCode permits UserErrorCode, UserOnboardingErrorCode, OauthUserErrorCode,
        DeletedUserErrorCode, RunningRoomErrorCode, RunningPlayerErrorCode, RunningMetricErrorCode,
        RunningRecordErrorCode, RunningComboErrorCode, ScheduledJobErrorCode, VersionNameErrorCode, PlatformErrorCode,
        UserRelationshipErrorCode, UserDeviceErrorCode, UserNotificationErrorCode, RecordCardErrorCode,
        RunningRoomChatErrorCode, PushCampaignErrorCode, SagaInstanceErrorCode {

    String getCode();

    String getMessage();
}
