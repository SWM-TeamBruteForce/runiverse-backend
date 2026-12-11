package com.runiverse.running_service.application.common.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum UserErrorCode implements ErrorCode {
    USER_NOT_FOUND("USER_NOT_FOUND", "사용자를 찾을 수 없습니다."),
    ALREADY_ONBOARDED("ALREADY_ONBOARDED", "이미 온보딩을 완료한 계정입니다."),
    ONBOARDING_NOT_COMPLETED("ONBOARDING_NOT_COMPLETED", "온보딩을 먼저 완료해 주세요."),
    NICKNAME_ALREADY_EXISTS("NICKNAME_ALREADY_EXISTS", "이미 사용 중인 닉네임입니다."),
    INVALID_CURRENT_PASSWORD("INVALID_CURRENT_PASSWORD", "현재 비밀번호가 올바르지 않습니다."),
    PASSWORD_NOT_SET("PASSWORD_NOT_SET", "소셜 로그인으로 가입한 계정은 비밀번호를 변경할 수 없습니다."),
    PROFILE_IMAGE_NOT_UPLOADED("PROFILE_IMAGE_NOT_UPLOADED", "업로드되지 않은 이미지입니다."),
    INVALID_PROFILE_IMAGE("INVALID_PROFILE_IMAGE", "프로필 이미지가 올바르지 않습니다."),
    BACKGROUND_IMAGE_NOT_UPLOADED("BACKGROUND_IMAGE_NOT_UPLOADED", "업로드되지 않은 이미지입니다."),
    INVALID_BACKGROUND_IMAGE("INVALID_BACKGROUND_IMAGE", "배경 이미지가 올바르지 않습니다."),
    ACCOUNT_DELETION_UNAVAILABLE("ACCOUNT_DELETION_UNAVAILABLE", "일시적인 오류로 탈퇴하지 못했습니다. 잠시 후 다시 시도해 주세요."),
    // 탈퇴를 받았지만 러닝 세션 정리가 끝나지 않았다(D-125) — 계정이 아직 남아 있어 로그인 · 재가입 · 자리를 막는다
    ACCOUNT_DELETION_IN_PROGRESS("ACCOUNT_DELETION_IN_PROGRESS", "탈퇴 처리 중입니다. 잠시 후 다시 시도해 주세요."),
    // 세션의 탈퇴 정리 완료(14-6)를 쓸 수 없다 — Kafka에서만 나며 REST로 나가지 않는다
    ACCOUNT_CLEANUP_NOT_APPLICABLE("ACCOUNT_CLEANUP_NOT_APPLICABLE", "탈퇴 정리 완료를 반영할 수 없습니다.");
    private final String code;
    private final String message;
}
