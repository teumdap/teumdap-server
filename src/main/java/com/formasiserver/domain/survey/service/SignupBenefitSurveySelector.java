package com.formasiserver.domain.survey.service;

import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyResponseStatus;
import com.formasiserver.domain.survey.entity.SurveyTargetCondition;
import com.formasiserver.domain.survey.repository.SurveyRepository;
import com.formasiserver.domain.survey.repository.SurveyResponseRepository;
import com.formasiserver.domain.survey.repository.SurveyResponseRepository.StatusCount;
import com.formasiserver.domain.survey.repository.SurveyTargetConditionRepository;
import com.formasiserver.domain.survey.utils.SurveyTargetMatcher;
import com.formasiserver.domain.user.dto.response.UserProfileResponse;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class SignupBenefitSurveySelector {

    private final SurveyRepository surveyRepository;
    private final SurveyResponseRepository responseRepository;
    private final SurveyTargetConditionRepository targetConditionRepository;

    public @Nullable Long selectForUnrewardedUser(UUID userId, UserProfileResponse profile) {
        List<Survey> candidates = surveyRepository.findOpenSignupBenefitSurveys(userId);
        if (candidates.isEmpty()) {
            return null;
        }

        Instant now = Instant.now();
        List<Long> surveyIds = candidates.stream().map(Survey::getId).toList();
        Map<Long, List<StatusCount>> counts = responseRepository.countRecruitmentForSurveys(surveyIds, now).stream()
                .collect(Collectors.groupingBy(StatusCount::getSurveyId));
        Map<Long, List<SurveyTargetCondition>> conditions = targetConditionRepository.findAllBySurvey_IdIn(surveyIds)
                .stream().collect(Collectors.groupingBy(condition -> condition.getSurvey().getId()));
        Map<Long, SurveyResponseStatus> ownStatuses = findOwnStatuses(userId, surveyIds, now);

        List<Long> availableSurveyIds = candidates.stream()
                .filter(survey -> canStart(survey, counts.getOrDefault(survey.getId(), List.of()),
                        conditions.getOrDefault(survey.getId(), List.of()), ownStatuses.get(survey.getId()), profile))
                .map(Survey::getId)
                .toList();
        return availableSurveyIds.stream()
                .filter(id -> ownStatuses.get(id) == SurveyResponseStatus.IN_PROGRESS)
                .findFirst()
                .orElseGet(() -> availableSurveyIds.isEmpty() ? null : availableSurveyIds.getFirst());
    }

    private Map<Long, SurveyResponseStatus> findOwnStatuses(UUID userId, List<Long> surveyIds, Instant now) {
        Map<Long, SurveyResponseStatus> ownStatuses = new HashMap<>();
        responseRepository.findHistoryForSurveys(userId, surveyIds).forEach(response -> {
            SurveyResponseStatus status = response.statusAt(now);
            if (status == SurveyResponseStatus.CONFIRMED || status == SurveyResponseStatus.IN_PROGRESS) {
                ownStatuses.merge(response.getSurvey().getId(), status,
                        (current, next) -> current == SurveyResponseStatus.CONFIRMED ? current : next);
            }
        });
        return ownStatuses;
    }

    private static boolean canStart(Survey survey, List<StatusCount> counts, List<SurveyTargetCondition> conditions,
            SurveyResponseStatus ownStatus, UserProfileResponse profile) {
        SurveyRecruitment seats = SurveyRecruitment.from(survey, counts);
        Map<String, List<String>> restrictions = SurveyTargetMatcher.restrictedConditions(conditions);
        boolean matched = SurveyTargetMatcher.findMismatches(survey, restrictions, profile).isEmpty();
        return SurveyStartActionUtils.evaluate(false, seats, matched, ownStatus, false).enabled();
    }
}
