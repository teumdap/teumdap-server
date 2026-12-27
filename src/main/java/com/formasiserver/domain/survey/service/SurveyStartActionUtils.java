package com.formasiserver.domain.survey.service;

import com.formasiserver.domain.survey.dto.response.SurveyDetailResponse.Action;
import com.formasiserver.domain.survey.dto.response.SurveyDetailResponse.ActionReason;
import com.formasiserver.domain.survey.entity.SurveyResponseStatus;
import com.formasiserver.domain.survey.entity.SurveyStatus;

final class SurveyStartActionUtils {

    private SurveyStartActionUtils() {
    }

    static Action evaluate(boolean ownSurvey, SurveyRecruitment seats, boolean matched,
            SurveyResponseStatus ownStatus, boolean signupBenefitReceived) {
        if (signupBenefitReceived) {
            return Action.disabled(ActionReason.SIGNUP_BENEFIT_ALREADY_GRANTED);
        }
        if (ownSurvey) {
            return Action.disabled(ActionReason.OWN_SURVEY);
        }
        if (ownStatus == SurveyResponseStatus.CONFIRMED) {
            return Action.disabled(ActionReason.ALREADY_RESPONDED);
        }
        if (seats.status() != SurveyStatus.OPEN) {
            return Action.disabled(ActionReason.SURVEY_CLOSED);
        }
        if (!matched) {
            return Action.disabled(ActionReason.PROFILE_MISMATCH);
        }
        if (seats.remaining() == 0 && ownStatus != SurveyResponseStatus.IN_PROGRESS) {
            return Action.disabled(ActionReason.NO_SLOT_AVAILABLE);
        }
        return Action.available();
    }
}
