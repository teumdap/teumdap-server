package com.formasiserver.global.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "올바르지 않은 요청입니다."),
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "입력값을 확인해주세요."),
    INVALID_NICKNAME(HttpStatus.BAD_REQUEST, "INVALID_NICKNAME", "닉네임은 한글, 영문, 숫자로 2~10자를 입력해주세요."),
    NICKNAME_ALREADY_IN_USE(HttpStatus.CONFLICT, "NICKNAME_ALREADY_IN_USE", "이미 사용 중인 닉네임입니다."),
    ONBOARDING_ALREADY_COMPLETED(HttpStatus.CONFLICT, "ONBOARDING_ALREADY_COMPLETED", "이미 프로필 입력을 완료했습니다."),
    INSUFFICIENT_HELP_TIME(HttpStatus.CONFLICT, "INSUFFICIENT_HELP_TIME", "필요한 도움 시간이 부족합니다."),
    OWN_SURVEY(HttpStatus.FORBIDDEN, "OWN_SURVEY", "내가 등록한 설문에는 참여할 수 없어요."),
    PROFILE_MISMATCH(HttpStatus.FORBIDDEN, "PROFILE_MISMATCH", "설문 참여 대상 조건에 맞지 않아요."),
    ALREADY_RESPONDED(HttpStatus.CONFLICT, "ALREADY_RESPONDED", "이미 응답한 설문이에요."),
    SURVEY_CLOSED(HttpStatus.CONFLICT, "SURVEY_CLOSED", "모집이 종료된 설문이에요."),
    SIGNUP_BENEFIT_ALREADY_GRANTED(HttpStatus.CONFLICT, "SIGNUP_BENEFIT_ALREADY_GRANTED", "이미 가입 혜택을 받은 계정이에요."),
    INVALID_SURVEY_TARGET_COUNT(HttpStatus.BAD_REQUEST, "INVALID_SURVEY_TARGET_COUNT",
            "추가할 인원은 1명 이상 입력해주세요."),
    SURVEY_RECRUITMENT_CHANGED(HttpStatus.CONFLICT, "SURVEY_RECRUITMENT_CHANGED",
            "모집 조건이나 필요한 도움 시간이 바뀌었어요. 다시 확인해주세요."),
    NO_SLOT_AVAILABLE(HttpStatus.CONFLICT, "NO_SLOT_AVAILABLE", "현재 참여할 수 있는 자리가 없어요."),
    DAILY_HELP_TIME_LIMIT_REACHED(HttpStatus.CONFLICT, "DAILY_HELP_TIME_LIMIT_REACHED", "하루에 200분이 최대예요."),
    RESPONSE_NOT_CERTIFIABLE(HttpStatus.CONFLICT, "RESPONSE_NOT_CERTIFIABLE", "이 응답은 인증할 수 없어요."),
    RESPONSE_ALREADY_REPORTED(HttpStatus.CONFLICT, "RESPONSE_ALREADY_REPORTED", "이미 신고한 응답이에요."),
    REPORT_WINDOW_EXPIRED(HttpStatus.CONFLICT, "REPORT_WINDOW_EXPIRED", "응답 제출 후 7일 이내에만 신고할 수 있어요."),
    REPORT_ALREADY_PROCESSED(HttpStatus.CONFLICT, "REPORT_ALREADY_PROCESSED", "이미 처리된 신고입니다."),
    REPORT_NOT_CANCELABLE(HttpStatus.CONFLICT, "REPORT_NOT_CANCELABLE", "회수 완료된 신고만 취소할 수 있습니다."),
    REPORT_REASON_OTHER_REQUIRED(HttpStatus.BAD_REQUEST, "REPORT_REASON_OTHER_REQUIRED", "기타 신고 사유를 입력해 주세요."),
    INVALID_SCREENSHOT(HttpStatus.BAD_REQUEST, "INVALID_SCREENSHOT", "10MB 이하의 JPG 또는 PNG 이미지를 올려주세요."),
    SCREENSHOT_STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "SCREENSHOT_STORAGE_UNAVAILABLE", "이미지 저장소에 연결할 수 없어요."),
    KAKAO_LOGIN_CANCELLED(HttpStatus.BAD_REQUEST, "KAKAO_LOGIN_CANCELLED", "카카오 로그인이 취소됐습니다."),
    OAUTH_STATE_INVALID(HttpStatus.BAD_REQUEST, "OAUTH_STATE_INVALID", "카카오 로그인을 처음부터 다시 시작해주세요."),
    BIRTH_DATE_UNAVAILABLE(HttpStatus.BAD_REQUEST, "BIRTH_DATE_UNAVAILABLE", "유효한 생년월일을 입력해주세요."),
    UNDER_MINIMUM_AGE(HttpStatus.FORBIDDEN, "UNDER_MINIMUM_AGE", "만 14세 이상만 이용할 수 있습니다."),
    KAKAO_AUTH_UNAVAILABLE(HttpStatus.BAD_GATEWAY, "KAKAO_AUTH_UNAVAILABLE", "카카오 로그인에 연결할 수 없습니다."),
    KAKAO_UNLINK_UNAVAILABLE(HttpStatus.BAD_GATEWAY, "KAKAO_UNLINK_UNAVAILABLE", "카카오 연결을 끊지 못했어요. 잠시 후 다시 시도해 주세요."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "인증이 필요합니다."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "FORBIDDEN", "접근 권한이 없습니다."),
    ACCOUNT_SUSPENDED(HttpStatus.FORBIDDEN, "ACCOUNT_SUSPENDED", "정지된 계정입니다."),
    ACCOUNT_WITHDRAWN(HttpStatus.FORBIDDEN, "ACCOUNT_WITHDRAWN", "탈퇴한 계정입니다."),
    PROFILE_REQUIRED(HttpStatus.FORBIDDEN, "PROFILE_REQUIRED", "프로필을 먼저 입력해주세요."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "NOT_FOUND", "요청한 리소스를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "지원하지 않는 HTTP 메서드입니다."),
    NOT_ACCEPTABLE(HttpStatus.NOT_ACCEPTABLE, "NOT_ACCEPTABLE", "요청한 응답 형식을 제공할 수 없습니다."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "지원하지 않는 요청 형식입니다."),
    INTERNAL_SERVER_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_SERVER_ERROR", "서버 오류가 발생했습니다.");

    private final HttpStatus status;
    private final String code;
    private final String message;

}
