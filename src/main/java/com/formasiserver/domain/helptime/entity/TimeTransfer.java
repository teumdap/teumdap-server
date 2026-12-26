package com.formasiserver.domain.helptime.entity;

import com.formasiserver.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "time_transfer")
public class TimeTransfer extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String type;

    @Column(name = "survey_id")
    private Long surveyId;

    @Column(name = "response_id")
    private Long responseId;

    public static TimeTransfer forSurveyRegistration(long surveyId) {
        TimeTransfer transfer = new TimeTransfer();
        transfer.type = "SURVEY_REGISTERED";
        transfer.surveyId = surveyId;
        return transfer;
    }

    public static TimeTransfer forSurveyTargetIncrease(long surveyId) {
        TimeTransfer transfer = new TimeTransfer();
        transfer.type = "SURVEY_TARGET_INCREASED";
        transfer.surveyId = surveyId;
        return transfer;
    }

    public static TimeTransfer forSurveyResponse(long surveyId, long responseId) {
        TimeTransfer transfer = new TimeTransfer();
        transfer.type = "SURVEY_RESPONSE_CONFIRMED";
        transfer.surveyId = surveyId;
        transfer.responseId = responseId;
        return transfer;
    }

    public static TimeTransfer forSignupBonusGrant(long surveyId, long responseId) {
        TimeTransfer transfer = new TimeTransfer();
        transfer.type = "SIGNUP_BONUS_GRANTED";
        transfer.surveyId = surveyId;
        transfer.responseId = responseId;
        return transfer;
    }

    public static TimeTransfer forSignupBonusExpiry() {
        TimeTransfer transfer = new TimeTransfer();
        transfer.type = "SIGNUP_BONUS_EXPIRED";
        return transfer;
    }

    public static TimeTransfer forReportReclaim(long surveyId, long responseId) {
        TimeTransfer transfer = new TimeTransfer();
        transfer.type = "SURVEY_RESPONSE_RECLAIMED";
        transfer.surveyId = surveyId;
        transfer.responseId = responseId;
        return transfer;
    }

    public static TimeTransfer forReportCancellation(long surveyId, long responseId) {
        TimeTransfer transfer = new TimeTransfer();
        transfer.type = "SURVEY_REPORT_CANCELED";
        transfer.surveyId = surveyId;
        transfer.responseId = responseId;
        return transfer;
    }

    public static TimeTransfer forSurveyCloseRefund(long surveyId, @Nullable Long responseId) {
        TimeTransfer transfer = new TimeTransfer();
        transfer.type = responseId == null ? "SURVEY_CLOSE_REFUND" : "SURVEY_SLOT_EXPIRED_REFUND";
        transfer.surveyId = surveyId;
        transfer.responseId = responseId;
        return transfer;
    }
}
