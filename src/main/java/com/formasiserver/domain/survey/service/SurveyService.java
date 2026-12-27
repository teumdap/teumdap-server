package com.formasiserver.domain.survey.service;

import com.formasiserver.domain.admin.dto.response.AdminSeedSurveyListResponse;
import com.formasiserver.domain.admin.dto.response.AdminSeedSurveyResponsesResponse;
import com.formasiserver.domain.helptime.service.HelpTimeService;
import com.formasiserver.domain.helptime.service.HelpTimeService.TargetIncreaseFunding;
import com.formasiserver.domain.notification.service.NotificationService;
import com.formasiserver.domain.survey.dto.request.MySurveyResponseFilter;
import com.formasiserver.domain.survey.dto.request.ReportSubmitRequest;
import com.formasiserver.domain.survey.dto.request.SurveyCreateRequest;
import com.formasiserver.domain.survey.dto.request.SurveyExploreCursor;
import com.formasiserver.domain.survey.dto.request.SurveyExploreDuration;
import com.formasiserver.domain.survey.dto.request.SurveyExploreSort;
import com.formasiserver.domain.survey.dto.request.SurveyListCursor;
import com.formasiserver.domain.survey.dto.request.SurveySubmitRequest;
import com.formasiserver.domain.survey.dto.request.SurveyTargetIncreaseRequest;
import com.formasiserver.domain.survey.dto.response.MyRegisteredSurveyResponse;
import com.formasiserver.domain.survey.dto.response.MySurveyResponse;
import com.formasiserver.domain.survey.dto.response.MySurveyResponse.Status;
import com.formasiserver.domain.survey.dto.response.ReceivedSurveyResponsesResponse;
import com.formasiserver.domain.survey.dto.response.ReceivedSurveyResponsesResponse.ReceivedResponse;
import com.formasiserver.domain.survey.dto.response.ReportDetailResponse;
import com.formasiserver.domain.survey.dto.response.ReportDetailResponse.EvidenceImage;
import com.formasiserver.domain.survey.dto.response.ReportSubmitResponse;
import com.formasiserver.domain.survey.dto.response.RespondentReportDetailResponse;
import com.formasiserver.domain.survey.dto.response.SurveyCloseResponse;
import com.formasiserver.domain.survey.dto.response.SurveyCreateResponse;
import com.formasiserver.domain.survey.dto.response.SurveyDetailResponse.Action;
import com.formasiserver.domain.survey.dto.response.SurveyDetailResponse.ActionReason;
import com.formasiserver.domain.survey.dto.response.SurveyDetailResponse.OwnResponse;
import com.formasiserver.domain.survey.dto.response.SurveyDetailResponse.Recruitment;
import com.formasiserver.domain.survey.dto.response.SurveyDetailResponse;
import com.formasiserver.domain.survey.dto.response.SurveyExploreItemResponse;
import com.formasiserver.domain.survey.dto.response.SurveyScreenshotAccessResponse;
import com.formasiserver.domain.survey.dto.response.SurveyScreenshotUploadResponse;
import com.formasiserver.domain.survey.dto.response.SurveyStartResponse;
import com.formasiserver.domain.survey.dto.response.SurveySubmitResponse;
import com.formasiserver.domain.survey.dto.response.SurveySubmitResponse.RejectionReason;
import com.formasiserver.domain.survey.dto.response.SurveyTargetIncreaseQuoteResponse;
import com.formasiserver.domain.survey.dto.response.SurveyTargetIncreaseResponse;
import com.formasiserver.domain.survey.entity.Report;
import com.formasiserver.domain.survey.entity.ReportReason;
import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyPurpose;
import com.formasiserver.domain.survey.entity.SurveyResponse;
import com.formasiserver.domain.survey.entity.SurveyResponseStatus;
import com.formasiserver.domain.survey.entity.SurveyStatus;
import com.formasiserver.domain.survey.entity.SurveyType;
import com.formasiserver.domain.survey.entity.SurveyTargetCondition;
import com.formasiserver.domain.survey.infra.SurveyScreenshotStorage;
import com.formasiserver.domain.survey.infra.SurveyScreenshotStorage.SignedRead;
import com.formasiserver.domain.survey.repository.ReportRepository;
import com.formasiserver.domain.survey.repository.SurveyPurposeRepository;
import com.formasiserver.domain.survey.repository.SurveyRepository;
import com.formasiserver.domain.survey.repository.SurveyResponseRepository;
import com.formasiserver.domain.survey.repository.SurveyResponseRepository.ResponseCandidate;
import com.formasiserver.domain.survey.repository.SurveyResponseRepository.StatusCount;
import com.formasiserver.domain.survey.repository.SurveyTargetConditionRepository;
import com.formasiserver.domain.survey.utils.SurveyCreateRequestValidator;
import com.formasiserver.domain.survey.utils.SurveyTargetMatcher;
import com.formasiserver.domain.user.dto.response.UserProfileResponse;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.entity.UserStatus;
import com.formasiserver.domain.user.repository.UserRepository;
import com.formasiserver.domain.user.service.UserService;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import com.formasiserver.global.response.CursorSliceResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.hibernate.exception.ConstraintViolationException;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class SurveyService {

    private static final ZoneId KOREA_ZONE = ZoneId.of("Asia/Seoul");
    private static final int PROFILE_EXPLORE_BATCH_SIZE = 100;
    private static final int PROFILE_EXPLORE_MAX_BATCHES = 5;
    private static final int RESPONSE_HISTORY_BATCH_SIZE = 100;
    private static final int RESPONSE_HISTORY_MAX_BATCHES = 5;
    private static final int DAILY_HELP_TIME_LIMIT = 200;
    private static final Duration SCREENSHOT_RETENTION = Duration.ofDays(30);
    private static final Duration SCREENSHOT_READ_TTL = Duration.ofMinutes(5);
    private static final Duration REPORT_WINDOW = Duration.ofDays(7);
    private static final String REPORT_UNIQUE_INDEX = "ux_report_survey_response";

    private final SurveyRepository surveyRepository;
    private final SurveyPurposeRepository surveyPurposeRepository;
    private final SurveyTargetConditionRepository targetConditionRepository;
    private final SurveyResponseRepository responseRepository;
    private final UserRepository userRepository;
    private final UserService userService;
    private final HelpTimeService helpTimeService;
    private final SurveyScreenshotStorage screenshotStorage;
    private final ReportRepository reportRepository;
    private final NotificationService notificationService;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorSliceResponse<SurveyExploreItemResponse> explore(UUID userId, @Nullable String cursor, int size,
            SurveyExploreDuration duration, SurveyExploreSort sort, boolean excludeParticipated,
            boolean excludeProfileMismatch) {
        validatePageSize(size);
        SurveyExploreCursor position = cursor == null ? null : SurveyExploreCursor.decode(cursor, sort);
        Instant now = Instant.now();
        int limit = size + 1;
        int batchSize = excludeProfileMismatch ? PROFILE_EXPLORE_BATCH_SIZE : limit;
        int maxBatches = excludeProfileMismatch ? PROFILE_EXPLORE_MAX_BATCHES : 1;
        UserProfileResponse profile = excludeProfileMismatch ? userService.getMyProfile(userId) : null;
        List<Survey> surveys = new ArrayList<>(limit);
        Map<Long, Map<String, List<String>>> conditionsBySurvey = new HashMap<>();
        boolean moreCandidates = false;
        for (int batchNumber = 1; batchNumber <= maxBatches && surveys.size() < limit; batchNumber++) {
            // Peek past the scan limit to distinguish an exhausted list from a bounded page.
            boolean lastProfileBatch = excludeProfileMismatch && batchNumber == maxBatches;
            int fetchSize = lastProfileBatch ? batchSize + 1 : batchSize;
            List<Survey> batch = surveyRepository.findOpenSurveys(
                    position, fetchSize, duration, sort, excludeParticipated ? userId : null);
            if (batch.isEmpty()) {
                break;
            }
            if (batch.size() > batchSize) {
                moreCandidates = true;
                batch = batch.subList(0, batchSize);
            }
            List<Long> batchIds = batch.stream().map(Survey::getId).toList();
            Map<Long, List<SurveyTargetCondition>> batchConditions = targetConditionRepository.findAllBySurvey_IdIn(batchIds)
                    .stream().collect(Collectors.groupingBy(condition -> condition.getSurvey().getId()));
            for (Survey survey : batch) {
                Map<String, List<String>> conditions = SurveyTargetMatcher.restrictedConditions(
                        batchConditions.getOrDefault(survey.getId(), List.of()));
                if (profile == null || SurveyTargetMatcher.findMismatches(survey, conditions, profile).isEmpty()) {
                    surveys.add(survey);
                    conditionsBySurvey.put(survey.getId(), conditions);
                    if (surveys.size() == limit) {
                        break;
                    }
                }
            }
            if (batch.size() < batchSize) {
                break;
            }
            position = explorePosition(batch.getLast());
        }
        boolean hasMoreMatches = surveys.size() > size;
        List<Survey> page = hasMoreMatches ? surveys.subList(0, size) : surveys;
        SurveyExploreCursor nextPosition = hasMoreMatches ? explorePosition(page.getLast())
                : moreCandidates ? position : null;
        String nextCursor = nextPosition == null ? null : nextPosition.encode(sort);
        List<Long> surveyIds = page.stream().map(Survey::getId).toList();
        Map<Long, List<StatusCount>> counts = recruitmentCounts(surveyIds, now);
        Set<Long> answeredMySurveyIds = surveyIds.isEmpty() ? Set.of()
                : responseRepository.findSurveyIdsByAuthorsWhoAnswered(surveyIds, userId);
        List<SurveyExploreItemResponse> content = page.stream().map(survey -> {
            SurveyRecruitment seats = SurveyRecruitment.from(survey, counts.getOrDefault(survey.getId(), List.of()));
            return new SurveyExploreItemResponse(survey.getId(), survey.getTitle(), survey.getDurationMinutes(),
                    survey.getPayMinutes(), survey.getMinAge(), survey.getMaxAge(),
                    conditionsBySurvey.get(survey.getId()),
                    survey.getTargetDescription(), seats.toResponse(survey.getTargetCount()),
                    StringUtils.hasText(survey.getRewardDescription()), answeredMySurveyIds.contains(survey.getId()));
        }).toList();
        return new CursorSliceResponse<>(content, new CursorSliceResponse.PageInfo(size, content.size(), nextCursor,
                nextPosition != null),
                new CursorSliceResponse.Sort(true, sort.name(), sort.isAscending() ? "ASC" : "DESC"));
    }

    private SurveyExploreCursor explorePosition(Survey survey) {
        return new SurveyExploreCursor(survey.getCreatedAt(), survey.getId(), survey.getDurationMinutes());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorSliceResponse<MyRegisteredSurveyResponse> findRegisteredSurveys(UUID userId,
            @Nullable String cursor, int size) {
        validatePageSize(size);
        String scope = "REGISTERED";
        SurveyListCursor position = cursor == null ? null : SurveyListCursor.decode(cursor, scope);
        Instant now = Instant.now();
        List<Survey> surveys = surveyRepository.findRegisteredPage(userId,
                position == null ? null : position.timestamp(), position == null ? null : position.id(),
                Limit.of(size + 1));
        boolean hasNext = surveys.size() > size;
        List<Survey> page = hasNext ? surveys.subList(0, size) : surveys;
        Map<Long, List<StatusCount>> counts = recruitmentCounts(page.stream().map(Survey::getId).toList(), now);
        List<MyRegisteredSurveyResponse> content = page.stream().map(survey -> {
            SurveyRecruitment seats = SurveyRecruitment.from(survey, counts.getOrDefault(survey.getId(), List.of()));
            return new MyRegisteredSurveyResponse(survey.getId(), survey.getTitle(), survey.getCreatedAt(),
                    survey.getClosedAt(), survey.getDurationMinutes(), seats.status(),
                    seats.toResponse(survey.getTargetCount()), seats.status() == SurveyStatus.OPEN, true);
        }).toList();
        String nextCursor = null;
        if (hasNext) {
            Survey last = page.getLast();
            nextCursor = new SurveyListCursor(last.getCreatedAt(), last.getId()).encode(scope);
        }
        return newestPage(content, size, nextCursor);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CursorSliceResponse<MySurveyResponse> findSurveyResponses(UUID userId, MySurveyResponseFilter filter,
            @Nullable String cursor, int size) {
        validatePageSize(size);
        String scope = "RESPONSES_" + filter.name();
        SurveyListCursor position = cursor == null ? null : SurveyListCursor.decode(cursor, scope);
        Instant now = Instant.now();
        Set<SurveyResponseStatus> candidateStatuses = filter.candidateStatuses();
        Set<Long> checkedSurveyIds = new HashSet<>();
        Map<Long, SurveyResponse> representatives = new HashMap<>();
        List<MySurveyResponse> content = new ArrayList<>(size);
        SurveyListCursor lastMatch = null;
        boolean moreCandidates = false;
        for (int batchNumber = 1; batchNumber <= RESPONSE_HISTORY_MAX_BATCHES; batchNumber++) {
            // Read one extra candidate on the last batch to detect whether the scan can continue.
            int fetchSize = batchNumber == RESPONSE_HISTORY_MAX_BATCHES
                    ? RESPONSE_HISTORY_BATCH_SIZE + 1 : RESPONSE_HISTORY_BATCH_SIZE;
            List<ResponseCandidate> candidates = responseRepository.findResponseCandidates(userId, candidateStatuses,
                    position == null ? null : position.timestamp(), position == null ? null : position.id(),
                    Limit.of(fetchSize));
            moreCandidates = candidates.size() > RESPONSE_HISTORY_BATCH_SIZE;
            int batchSize = Math.min(candidates.size(), RESPONSE_HISTORY_BATCH_SIZE);
            List<ResponseCandidate> batch = candidates.subList(0, batchSize);
            List<Long> uncheckedSurveyIds = batch.stream().map(ResponseCandidate::getSurveyId)
                    .filter(checkedSurveyIds::add).toList();
            if (!uncheckedSurveyIds.isEmpty()) {
                representatives.putAll(findResponseRepresentatives(userId, uncheckedSurveyIds, now));
            }

            for (ResponseCandidate candidate : batch) {
                SurveyResponse representative = representatives.get(candidate.getSurveyId());
                if (representative == null || representative.getId() != candidate.getId()) {
                    continue;
                }
                if (content.size() == size) {
                    return newestPage(content, size, Objects.requireNonNull(lastMatch).encode(scope));
                }
                content.add(toListResponse(representative, now));
                lastMatch = new SurveyListCursor(candidate.getActivityAt(), candidate.getId());
            }
            if (batchSize < RESPONSE_HISTORY_BATCH_SIZE) {
                break;
            }
            ResponseCandidate lastCandidate = batch.getLast();
            position = new SurveyListCursor(lastCandidate.getActivityAt(), lastCandidate.getId());
        }
        return newestPage(content, size, moreCandidates ? Objects.requireNonNull(position).encode(scope) : null);
    }

    private Map<Long, SurveyResponse> findResponseRepresentatives(UUID userId, List<Long> surveyIds, Instant now) {
        // Use each survey's full history, independent of the tab and the current scan position.
        Map<Long, List<SurveyResponse>> history = responseRepository.findHistoryForSurveys(userId, surveyIds).stream()
                .collect(Collectors.groupingBy(response -> response.getSurvey().getId()));
        Map<Long, List<StatusCount>> counts = recruitmentCounts(surveyIds, now);
        Comparator<SurveyResponse> preference = Comparator
                .comparingInt((SurveyResponse response) -> responsePriority(response.statusAt(now)))
                .thenComparingLong(SurveyResponse::getId);
        Map<Long, SurveyResponse> representatives = new HashMap<>();
        history.forEach((surveyId, attempts) -> {
            SurveyRecruitment recruitment = SurveyRecruitment.from(attempts.getFirst().getSurvey(),
                    counts.getOrDefault(surveyId, List.of()));
            attempts.stream().filter(response -> isVisible(response, recruitment, now)).max(preference)
                    .ifPresent(response -> representatives.put(surveyId, response));
        });
        return representatives;
    }

    private static void validatePageSize(int size) {
        if (size < 1 || size > 50) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
    }

    private static <T> CursorSliceResponse<T> newestPage(List<T> content, int size, @Nullable String nextCursor) {
        return new CursorSliceResponse<>(content,
                new CursorSliceResponse.PageInfo(size, content.size(), nextCursor, nextCursor != null),
                new CursorSliceResponse.Sort(true, "NEWEST", "DESC"));
    }

    @Transactional
    public SurveyCloseResponse closeEarly(UUID userId, long surveyId) {
        requireActiveUser(userId);
        Survey survey = surveyRepository.findForUpdateByIdAndUser_UserId(surveyId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        return closeEarly(survey, null);
    }

    @Transactional
    public SurveyCloseResponse closeSeedSurvey(long surveyId, UUID adminId) {
        Survey survey = surveyRepository.findForUpdateByIdAndUser_UserId(surveyId, requireBonusIssuer().getUserId())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        return closeEarly(survey, adminId);
    }

    // 탈퇴 상태 변경과 같은 트랜잭션에서 실행해 새 슬롯 생성과 제출을 막는다.
    @Transactional
    public void settleSurveysOnWithdrawal(UUID userId) {
        userRepository.findByUserId(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        List<Survey> surveys = surveyRepository.findForUpdateOnWithdrawal(userId, Instant.now());
        if (surveys.isEmpty()) {
            return;
        }

        // 대상 설문을 모두 잠근 뒤 반환 계정도 공통 순서로 잠근다.
        helpTimeService.lockSurveyRefundAccounts(surveys.stream()
                .map(survey -> survey.getUser().getUserId()).distinct().toList());
        Instant now = Instant.now();
        for (Survey survey : surveys) {
            if (survey.isOwnedBy(userId)) {
                SurveyRecruitment seats = SurveyRecruitment.from(survey,
                        responseRepository.countRecruitmentByStatus(survey.getId(), now));
                if (seats.status() == SurveyStatus.OPEN) {
                    closeEarly(survey, null, seats, now);
                }
            } else {
                for (SurveyResponse response : responseRepository.findSlotsToReleaseOnWithdrawal(
                        survey.getId(), userId, now)) {
                    if (response.isCloseRefundPending()) {
                        settleCloseRefund(survey, response, now);
                    }
                    response.release();
                }
            }
        }
    }

    private SurveyCloseResponse closeEarly(Survey survey, @Nullable UUID adminId) {
        Instant now = Instant.now();
        SurveyRecruitment seats = SurveyRecruitment.from(survey,
                responseRepository.countRecruitmentByStatus(survey.getId(), now));
        if (seats.status() != SurveyStatus.OPEN) {
            throw new ApiException(ErrorCode.SURVEY_CLOSED);
        }
        return closeEarly(survey, adminId, seats, now);
    }

    private SurveyCloseResponse closeEarly(Survey survey, @Nullable UUID adminId, SurveyRecruitment seats, Instant now) {
        long surveyId = survey.getId();
        if (seats.inProgress() > 0) {
            responseRepository.retainActiveSlotsOnClose(surveyId, now);
        }
        int unusedMinutes = Math.toIntExact(seats.remaining() * survey.getPayMinutes());
        int returnedMinutes = unusedMinutes == 0 ? 0
                : helpTimeService.refundSurveyReserve(survey, null, unusedMinutes, now);
        if (adminId == null) {
            survey.closeEarly(now);
        } else {
            survey.closeAsAdmin(adminId, now);
        }
        return new SurveyCloseResponse(surveyId, survey.getStatus(), now, returnedMinutes,
                Math.toIntExact(seats.inProgress() * survey.getPayMinutes()));
    }

    @Transactional
    public void settleExpiredCloseRefunds(long surveyId) {
        Survey survey = surveyRepository.findForUpdateById(surveyId).orElse(null);
        if (survey == null) {
            return;
        }
        settleExpiredCloseRefunds(survey, Instant.now());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SurveyTargetIncreaseQuoteResponse quoteTargetIncrease(UUID userId, long surveyId, int additionalCount) {
        requireActiveUser(userId);
        Survey survey = surveyRepository.findByIdAndUser_UserId(surveyId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        int targetCount = calculateIncreasedTarget(survey, additionalCount);
        Instant now = Instant.now();
        SurveyRecruitment seats = SurveyRecruitment.from(survey, responseRepository.countRecruitmentByStatus(surveyId, now));
        int expiredRefundMinutes = survey.getStatus() == SurveyStatus.CLOSED
                ? Math.toIntExact(survey.getPayMinutes()
                        * responseRepository.countBySurvey_IdAndCloseRefundPendingTrueAndExpiresAtLessThanEqual(surveyId, now))
                : 0;
        TargetIncreaseFunding funding = helpTimeService.quoteTargetIncrease(survey,
                targetIncreaseFundingMinutes(survey, seats, targetCount), expiredRefundMinutes, now);
        return new SurveyTargetIncreaseQuoteResponse(surveyId, targetCount, seats.status(), survey.getTargetCount(),
                funding.requiredMinutes(), funding.availableMinutes(),
                Math.max(0, funding.requiredMinutes() - funding.availableMinutes()));
    }

    @Transactional
    public SurveyTargetIncreaseResponse increaseTarget(UUID userId, long surveyId, SurveyTargetIncreaseRequest request) {
        requireActiveUserForUpdate(userId);
        Survey survey = surveyRepository.findForUpdateByIdAndUser_UserId(surveyId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        Instant now = Instant.now();
        SurveyRecruitment seats = SurveyRecruitment.from(survey, responseRepository.countRecruitmentByStatus(surveyId, now));
        if (seats.status() != request.expectedStatus() || survey.getTargetCount() != request.expectedTargetCount()) {
            throw new ApiException(ErrorCode.SURVEY_RECRUITMENT_CHANGED);
        }
        int targetCount = calculateIncreasedTarget(survey, request.additionalCount());
        boolean reopeningEarlyClosed = survey.getStatus() == SurveyStatus.CLOSED;
        if (reopeningEarlyClosed) {
            settleExpiredCloseRefunds(survey, now);
        }
        long balanceAfter = helpTimeService.reserveForSurveyTargetIncrease(survey,
                targetIncreaseFundingMinutes(survey, seats, targetCount), request.expectedRequiredMinutes(), now);
        if (reopeningEarlyClosed) {
            responseRepository.clearCloseRefundsOnReopen(surveyId);
        }
        survey.increaseTarget(targetCount);
        Recruitment recruitment = new Recruitment(targetCount, seats.confirmed(), seats.inProgress(),
                targetCount - seats.confirmed() - seats.inProgress());
        return new SurveyTargetIncreaseResponse(surveyId, survey.getStatus(), recruitment,
                request.expectedRequiredMinutes(), balanceAfter);
    }

    private void settleExpiredCloseRefunds(Survey survey, Instant now) {
        for (SurveyResponse response : responseRepository.findExpiredCloseRefunds(survey.getId(), now)) {
            settleCloseRefund(survey, response, now);
        }
    }

    private void settleCloseRefund(Survey survey, SurveyResponse response, Instant now) {
        helpTimeService.refundSurveyReserve(survey, response.getId(), survey.getPayMinutes(), now);
        response.settleCloseRefund();
    }

    private static int calculateIncreasedTarget(Survey survey, int additionalCount) {
        if (additionalCount <= 0) {
            throw new ApiException(ErrorCode.INVALID_SURVEY_TARGET_COUNT);
        }
        long targetCount = (long) survey.getTargetCount() + additionalCount;
        if (targetCount > Integer.MAX_VALUE
                || targetCount * Math.max(survey.getDurationMinutes(), survey.getPayMinutes()) > Integer.MAX_VALUE) {
            throw ApiException.withMessage(ErrorCode.INVALID_SURVEY_TARGET_COUNT,
                    "목표 인원에 필요한 도움 시간이 처리할 수 있는 범위를 넘었어요.");
        }
        return (int) targetCount;
    }

    private static int targetIncreaseFundingMinutes(Survey survey, SurveyRecruitment seats, int targetCount) {
        long fundedCount = survey.getStatus() == SurveyStatus.CLOSED ? seats.confirmed() : survey.getTargetCount();
        return Math.toIntExact((targetCount - fundedCount) * survey.getPayMinutes());
    }

    @Transactional
    public ReceivedSurveyResponsesResponse findReceivedResponses(UUID userId, long surveyId) {
        requireActiveUser(userId);
        Survey survey = surveyRepository.findByIdAndUser_UserId(surveyId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        return findReceivedResponses(survey);
    }

    @Transactional
    public AdminSeedSurveyResponsesResponse findSeedResponses(long surveyId) {
        Survey survey = surveyRepository.findByIdAndUser_UserId(surveyId, requireBonusIssuer().getUserId())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        return new AdminSeedSurveyResponsesResponse(survey.getRegisteredBy(), survey.getCreatedAt(),
                survey.getClosedBy(), survey.getClosedAt(), findReceivedResponses(survey));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminSeedSurveyListResponse findSeedSurveys(String keyword, Pageable pageable) {
        Slice<Survey> page = surveyRepository.findSeedSurveys(requireBonusIssuer().getUserId(), keyword.strip(), pageable);
        List<Long> surveyIds = page.getContent().stream().map(Survey::getId).toList();
        if (surveyIds.isEmpty()) {
            return new AdminSeedSurveyListResponse(List.of(), false);
        }

        Map<Long, List<StatusCount>> counts = recruitmentCounts(surveyIds, Instant.now());
        Map<Long, List<SurveyTargetCondition>> conditions = targetConditionRepository.findAllBySurvey_IdIn(surveyIds)
                .stream().collect(Collectors.groupingBy(condition -> condition.getSurvey().getId()));
        List<AdminSeedSurveyListResponse.Item> items = page.getContent().stream().map(survey -> {
            long surveyId = survey.getId();
            SurveyRecruitment recruitment = SurveyRecruitment.from(survey, counts.getOrDefault(surveyId, List.of()));
            var target = new AdminSeedSurveyListResponse.Target(survey.getMinAge(), survey.getMaxAge(),
                    SurveyTargetMatcher.restrictedConditions(conditions.getOrDefault(surveyId, List.of())),
                    survey.getTargetDescription());
            return new AdminSeedSurveyListResponse.Item(surveyId, survey.getSurveyType(),
                    survey.getCreatedAt().atZone(KOREA_ZONE).toOffsetDateTime(), survey.getTitle(), survey.getExternalUrl(),
                    survey.getDurationMinutes(), target, survey.getTargetCount(), recruitment.confirmed(),
                    recruitment.inProgress());
        }).toList();
        return new AdminSeedSurveyListResponse(items, page.hasNext());
    }

    private ReceivedSurveyResponsesResponse findReceivedResponses(Survey survey) {
        long surveyId = survey.getId();
        Instant now = Instant.now();
        Instant lastViewedResponseSubmittedAt = survey.getLastViewedResponseSubmittedAt();
        SurveyRecruitment seats = SurveyRecruitment.from(survey, responseRepository.countRecruitmentByStatus(surveyId, now));
        Map<Long, Report> reports = reportRepository.findAllBySurveyResponse_Survey_Id(surveyId).stream()
                .collect(Collectors.toMap(report -> report.getSurveyResponse().getId(), Function.identity()));
        List<ReceivedResponse> responses = responseRepository.findReceivedResponses(surveyId).stream()
                .map(response -> toReceivedResponse(response, lastViewedResponseSubmittedAt, reports.get(response.getId()), now))
                .toList();
        if (!responses.isEmpty()) {
            surveyRepository.advanceViewedResponse(surveyId, responses.getFirst().submittedAt());
        }
        return new ReceivedSurveyResponsesResponse(surveyId, survey.getTitle(), survey.getDurationMinutes(),
                seats.status(), seats.toResponse(survey.getTargetCount()), responses);
    }

    @Transactional(readOnly = true)
    public SurveyScreenshotAccessResponse getReceivedResponseScreenshot(UUID userId, long surveyId, long responseId) {
        SurveyResponse response = requireOwnedConfirmedResponse(userId, surveyId, responseId);
        return getReceivedResponseScreenshot(response);
    }

    @Transactional(readOnly = true)
    public SurveyScreenshotAccessResponse getSeedResponseScreenshot(long surveyId, long responseId) {
        UUID issuerId = requireBonusIssuer().getUserId();
        return getReceivedResponseScreenshot(findOwnedConfirmedResponse(issuerId, surveyId, responseId));
    }

    private SurveyScreenshotAccessResponse getReceivedResponseScreenshot(SurveyResponse response) {
        Duration ttl = screenshotReadTtl(response);
        if (ttl.isZero()) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
        SignedRead view = screenshotStorage.presignView(response.getScreenshotKey(), ttl);
        SignedRead download = screenshotStorage.presignDownload(response.getScreenshotKey(), ttl, response.getId());
        Instant expiresAt = view.expiresAt().isBefore(download.expiresAt()) ? view.expiresAt() : download.expiresAt();
        return new SurveyScreenshotAccessResponse(view.url(), download.url(), expiresAt);
    }

    @Transactional(readOnly = true)
    public SurveyScreenshotUploadResponse createReportEvidenceUpload(UUID userId, long surveyId, long responseId,
            String contentType) {
        requireReportableResponse(userId, surveyId, responseId);
        return screenshotStorage.presignReportEvidenceUpload(surveyId, responseId, contentType);
    }

    @Transactional
    public ReportSubmitResponse submitReport(UUID userId, long surveyId, long responseId, ReportSubmitRequest request) {
        SurveyResponse response = requireReportableResponse(userId, surveyId, responseId);
        if (request.reason() == ReportReason.OTHER && !StringUtils.hasText(request.reasonOther())) {
            throw new ApiException(ErrorCode.REPORT_REASON_OTHER_REQUIRED);
        }
        List<String> evidenceKeys = request.evidenceKeys().stream().distinct().toList();
        evidenceKeys.forEach(key -> screenshotStorage.validateReportEvidence(surveyId, responseId, key));

        String reasonOther = request.reason() == ReportReason.OTHER ? request.reasonOther() : null;
        Report report = Report.submit(response, request.reason(), reasonOther, request.details(), evidenceKeys);
        try {
            reportRepository.save(report);
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && REPORT_UNIQUE_INDEX.equals(violation.getConstraintName())) {
                throw new ApiException(ErrorCode.RESPONSE_ALREADY_REPORTED, exception);
            }
            throw exception;
        }
        return new ReportSubmitResponse(report.getId(), report.getStatus());
    }

    @Transactional(readOnly = true)
    public ReportDetailResponse getReportDetail(UUID userId, long surveyId, long responseId) {
        SurveyResponse response = requireOwnedConfirmedResponse(userId, surveyId, responseId);
        Report report = reportRepository.findBySurveyResponse_Id(responseId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        List<EvidenceImage> evidenceImages = report.getEvidence().stream()
                .map(evidence -> screenshotStorage.presignView(evidence.getObjectKey(), SCREENSHOT_READ_TTL))
                .map(signed -> new EvidenceImage(signed.url(), signed.expiresAt()))
                .toList();
        return new ReportDetailResponse(report.getId(), report.getStatus(), report.getCreatedAt(),
                surveyId, response.getSurvey().getTitle(), responseId, responseNickname(response.getUser()),
                response.getSubmittedAt(), report.getReclaimedMinutes(), report.getReporterDebitedMinutes(),
                report.getReason(), report.getReasonOther(),
                report.getDetails(), evidenceImages);
    }

    @Transactional(readOnly = true)
    public RespondentReportDetailResponse getRespondentReportDetail(UUID userId, long reportId) {
        requireActiveUser(userId);
        Report report = reportRepository.findByIdAndStatusInAndSurveyResponse_User_UserId(
                        reportId, List.of(Report.Status.RECLAIMED, Report.Status.CANCELED), userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        SurveyResponse response = report.getSurveyResponse();
        return new RespondentReportDetailResponse(report.getId(), report.getStatus(), report.getCreatedAt(),
                response.getSurvey().getTitle(), response.getSubmittedAt(), response.getPaidMinutes(),
                report.getReason(), report.getReclaimExplanation());
    }

    private SurveyResponse requireReportableResponse(UUID userId, long surveyId, long responseId) {
        return requireReportableResponse(requireOwnedConfirmedResponse(userId, surveyId, responseId));
    }

    public SurveyResponse lockReportableSeedResponse(long surveyId, long responseId) {
        surveyRepository.findForUpdateByIdAndUser_UserId(surveyId, requireBonusIssuer().getUserId())
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        return requireReportableResponse(findConfirmedResponse(surveyId, responseId));
    }

    private SurveyResponse requireReportableResponse(SurveyResponse response) {
        if (reportRepository.existsBySurveyResponse_Id(response.getId())) {
            throw new ApiException(ErrorCode.RESPONSE_ALREADY_REPORTED);
        }
        if (!isWithinReportWindow(response.getSubmittedAt(), Instant.now())) {
            throw new ApiException(ErrorCode.REPORT_WINDOW_EXPIRED);
        }
        return response;
    }

    private static boolean isWithinReportWindow(@Nullable Instant submittedAt, Instant now) {
        return submittedAt != null && now.isBefore(submittedAt.plus(REPORT_WINDOW));
    }

    private SurveyResponse requireOwnedConfirmedResponse(UUID userId, long surveyId, long responseId) {
        requireActiveUser(userId);
        return findOwnedConfirmedResponse(userId, surveyId, responseId);
    }

    private SurveyResponse findOwnedConfirmedResponse(UUID userId, long surveyId, long responseId) {
        surveyRepository.findByIdAndUser_UserId(surveyId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        return findConfirmedResponse(surveyId, responseId);
    }

    private SurveyResponse findConfirmedResponse(long surveyId, long responseId) {
        return responseRepository.findByIdAndSurvey_IdAndStatus(responseId, surveyId, SurveyResponseStatus.CONFIRMED)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
    }

    @Transactional
    public SurveyCreateResponse register(UUID userId, SurveyCreateRequest request) {
        return register(Survey.builder().user(requireActiveUserForUpdate(userId)).surveyType(SurveyType.GENERAL), request);
    }

    @Transactional
    public SurveyCreateResponse registerSeedSurvey(UUID adminId, SurveyType surveyType, SurveyCreateRequest request) {
        if (surveyType == null || surveyType == SurveyType.GENERAL) {
            throw ApiException.withMessage(ErrorCode.INVALID_REQUEST, "가입 혜택용 또는 순환용 시드 설문을 선택해주세요.");
        }
        User owner = requireBonusIssuer();
        return register(Survey.builder().user(owner).registeredBy(adminId).surveyType(surveyType), request);
    }

    private User requireBonusIssuer() {
        return userRepository.findBonusIssuer()
                .orElseThrow(() -> new ApiException(ErrorCode.INTERNAL_SERVER_ERROR));
    }

    private SurveyCreateResponse register(Survey.SurveyBuilder builder, SurveyCreateRequest request) {
        SurveyCreateRequestValidator.validate(request);

        Survey survey = surveyRepository.save(builder
                .title(request.title())
                .externalUrl(request.externalUrl())
                .targetCount(request.targetCount())
                .durationMinutes(request.durationMinutes())
                .targetDescription(request.targetDescription())
                .rewardDescription(request.rewardDescription())
                .introduction(request.introduction())
                .minAge(request.minAge())
                .maxAge(request.maxAge())
                .build());
        surveyPurposeRepository.save(SurveyPurpose.of(survey, request.purpose(), request.purposeOther(),
                request.method(), request.methodOther()));
        if (request.targetConditions() != null) {
            targetConditionRepository.saveAll(request.targetConditions().entrySet().stream()
                    .flatMap(entry -> entry.getValue().stream()
                            .map(value -> SurveyTargetCondition.of(survey, entry.getKey(), value)))
                    .toList());
        }

        int chargedMinutes = Math.multiplyExact(survey.getPayMinutes(), survey.getTargetCount());
        long balanceAfter = helpTimeService.reserveForSurveyRegistration(survey);
        return new SurveyCreateResponse(survey.getId(), survey.getStatus(), chargedMinutes, balanceAfter);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SurveyDetailResponse getDetail(UUID userId, long surveyId) {
        UserProfileResponse profile = userService.getMyProfile(userId);
        Survey survey = surveyRepository.findById(surveyId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        Map<String, List<String>> conditions = SurveyTargetMatcher.restrictedConditions(
                targetConditionRepository.findAllBySurvey_Id(surveyId));
        Map<String, List<String>> profileMismatches = SurveyTargetMatcher.findMismatches(survey, conditions, profile);
        boolean matched = profileMismatches.isEmpty();

        Instant now = Instant.now();
        SurveyRecruitment seats = SurveyRecruitment.from(survey, responseRepository.countRecruitmentByStatus(surveyId, now));
        Recruitment recruitment = seats.toResponse(survey.getTargetCount());
        SurveyResponse response = findOwnResponse(surveyId, userId, now).orElse(null);
        OwnResponse ownResponse = response == null ? null : new OwnResponse(response.getId(), response.statusAt(now));
        boolean ownSurvey = survey.isOwnedBy(userId);
        Action startAction = hasReceivedSignupBenefit(survey, userId)
                ? Action.disabled(ActionReason.SIGNUP_BENEFIT_ALREADY_GRANTED)
                : startAction(ownSurvey, seats.status(), matched, seats.remaining(), ownResponse);
        Action certificationAction = certificationAction(seats, startAction, response, ownResponse);

        return new SurveyDetailResponse(surveyId, survey.getTitle(), survey.getCreatedAt(), survey.getDurationMinutes(),
                survey.getPayMinutes(), survey.getMinAge(), survey.getMaxAge(), conditions, survey.getTargetDescription(),
                survey.getRewardDescription(), survey.getIntroduction(), seats.status(), recruitment, matched,
                profileMismatches, ownResponse, startAction, certificationAction);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public SurveyStartResponse start(UUID userId, long surveyId) {
        User user = requireActiveUserForUpdate(userId);
        UserProfileResponse profile = userService.getMyProfile(userId);
        Survey survey = surveyRepository.findForUpdateById(surveyId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        requireSignupBenefitEligibility(survey, userId);
        if (survey.isOwnedBy(userId)) {
            throw new ApiException(ErrorCode.OWN_SURVEY);
        }
        if (responseRepository.findFirstBySurvey_IdAndUser_UserIdAndStatusOrderByIdDesc(
                surveyId, userId, SurveyResponseStatus.CONFIRMED).isPresent()) {
            throw new ApiException(ErrorCode.ALREADY_RESPONDED);
        }

        Map<String, List<String>> conditions = SurveyTargetMatcher.restrictedConditions(
                targetConditionRepository.findAllBySurvey_Id(surveyId));
        Instant now = Instant.now();
        SurveyRecruitment seats = SurveyRecruitment.from(survey,
                responseRepository.countRecruitmentByStatus(surveyId, now));
        if (seats.status() != SurveyStatus.OPEN) {
            throw new ApiException(ErrorCode.SURVEY_CLOSED);
        }
        if (!SurveyTargetMatcher.findMismatches(survey, conditions, profile).isEmpty()) {
            throw new ApiException(ErrorCode.PROFILE_MISMATCH);
        }

        Optional<SurveyResponse> existing =
                responseRepository.findFirstBySurvey_IdAndUser_UserIdAndStatusAndExpiresAtAfterOrderByIdDesc(
                        surveyId, userId, SurveyResponseStatus.IN_PROGRESS, now);
        if (existing.isPresent()) {
            return new SurveyStartResponse(existing.get().getId(), survey.getExternalUrl());
        }
        if (seats.remaining() == 0) {
            throw new ApiException(ErrorCode.NO_SLOT_AVAILABLE);
        }
        LocalDate today = now.atZone(KOREA_ZONE).toLocalDate();
        long minutes = responseRepository.sumEarnedAndInProgressMinutes(userId, today.atStartOfDay(KOREA_ZONE).toInstant(),
                today.plusDays(1).atStartOfDay(KOREA_ZONE).toInstant(), now);
        if (minutes >= DAILY_HELP_TIME_LIMIT) {
            throw new ApiException(ErrorCode.DAILY_HELP_TIME_LIMIT_REACHED);
        }

        SurveyResponse response = responseRepository.save(SurveyResponse.start(survey, user, now));
        return new SurveyStartResponse(response.getId(), survey.getExternalUrl());
    }

    @Transactional(readOnly = true)
    public SurveyScreenshotUploadResponse createScreenshotUpload(UUID userId, long surveyId, long responseId,
            String contentType) {
        requireActiveUser(userId);
        SurveyResponse response = responseRepository.findByIdAndSurvey_IdAndUser_UserId(responseId, surveyId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        requireSignupBenefitEligibility(response.getSurvey(), userId);
        if (responseRepository.findFirstBySurvey_IdAndUser_UserIdAndStatusOrderByIdDesc(
                surveyId, userId, SurveyResponseStatus.CONFIRMED).isPresent()) {
            throw new ApiException(ErrorCode.ALREADY_RESPONDED);
        }

        if (response.getStatus() == SurveyResponseStatus.REJECTED) {
            throw new ApiException(ErrorCode.RESPONSE_NOT_CERTIFIABLE);
        }
        return screenshotStorage.presignUpload(surveyId, responseId, contentType);
    }

    @Transactional
    public SurveySubmitResponse submit(UUID userId, long surveyId, long responseId, SurveySubmitRequest request) {
        requireActiveUserForUpdate(userId);
        Survey survey = surveyRepository.findForUpdateById(surveyId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        SurveyResponse response = responseRepository.findByIdAndSurvey_IdAndUser_UserId(responseId, surveyId, userId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (response.getSubmittedAt() != null) {
            return submissionResult(userId, response, helpTimeService.getBalanceMinutes(userId));
        }
        requireSignupBenefitEligibility(survey, userId);
        if (responseRepository.findFirstBySurvey_IdAndUser_UserIdAndStatusOrderByIdDesc(
                surveyId, userId, SurveyResponseStatus.CONFIRMED).isPresent()) {
            throw new ApiException(ErrorCode.ALREADY_RESPONDED);
        }

        screenshotStorage.validateUploadedObject(surveyId, responseId, request.objectKey());
        Instant now = Instant.now();
        SurveyRecruitment seats = SurveyRecruitment.from(survey,
                responseRepository.countRecruitmentByStatus(surveyId, now));
        SurveyResponseStatus slotStatus = response.statusAt(now);
        boolean accepted = seats.canCertify(response, slotStatus);
        if (!accepted) {
            response.finish(now, request.objectKey(), request.perceivedDuration(), false);
            return submissionResult(userId, response, helpTimeService.getBalanceMinutes(userId));
        }

        if (slotStatus == SurveyResponseStatus.EXPIRED) {
            responseRepository.findFirstBySurvey_IdAndUser_UserIdAndStatusAndExpiresAtAfterOrderByIdDesc(
                    surveyId, userId, SurveyResponseStatus.IN_PROGRESS, now).ifPresent(SurveyResponse::release);
        }
        response.finish(now, request.objectKey(), request.perceivedDuration(), true);
        long balance = helpTimeService.payForSurveyResponse(response, now);
        notificationService.recordNewSurveyResponse(survey, response.getId(), now);
        if (seats.status() == SurveyStatus.OPEN && seats.confirmed() + 1 == survey.getTargetCount()) {
            survey.reachGoal(now);
            notificationService.recordSurveyGoalReached(survey, response.getId(), now);
        }
        return submissionResult(userId, response, balance);
    }

    private Map<Long, List<StatusCount>> recruitmentCounts(Collection<Long> surveyIds, Instant now) {
        if (surveyIds.isEmpty()) {
            return Map.of();
        }
        return responseRepository.countRecruitmentForSurveys(surveyIds, now).stream()
                .collect(Collectors.groupingBy(StatusCount::getSurveyId));
    }

    private ReceivedResponse toReceivedResponse(SurveyResponse response, @Nullable Instant lastViewedResponseSubmittedAt,
            @Nullable Report report, Instant now) {
        Instant submittedAt = response.getSubmittedAt();
        boolean newResponse = lastViewedResponseSubmittedAt == null || submittedAt.isAfter(lastViewedResponseSubmittedAt);
        Duration ttl = screenshotReadTtl(response);
        SignedRead preview = ttl.isZero() ? null : screenshotStorage.presignView(response.getScreenshotKey(), ttl);
        boolean canReport = report == null && isWithinReportWindow(submittedAt, now);
        return new ReceivedResponse(response.getId(), responseNickname(response.getUser()), submittedAt,
                response.getPerceivedDuration(), newResponse, preview == null ? null : preview.url(),
                preview == null ? null : preview.expiresAt(), canReport, report == null ? null : report.getId(),
                report == null ? null : report.getStatus());
    }

    private static String responseNickname(User respondent) {
        return Objects.requireNonNullElse(respondent.historyNickname(), "사용자");
    }

    private static Duration screenshotReadTtl(SurveyResponse response) {
        if (response.getScreenshotKey() == null || response.getSubmittedAt() == null) {
            return Duration.ZERO;
        }
        Instant retainedUntil = response.getSubmittedAt().plus(SCREENSHOT_RETENTION);
        long secondsLeft = Duration.between(Instant.now(), retainedUntil).getSeconds();
        return Duration.ofSeconds(Math.max(0, Math.min(secondsLeft, SCREENSHOT_READ_TTL.toSeconds())));
    }

    private static MySurveyResponse toListResponse(SurveyResponse response, Instant now) {
        Survey survey = response.getSurvey();
        return switch (response.statusAt(now)) {
            case CONFIRMED -> new MySurveyResponse(survey.getId(), response.getId(), survey.getTitle(),
                    Status.ACCEPTED, response.getSubmittedAt(), Objects.requireNonNullElse(response.getPaidMinutes(), 0),
                    null, false);
            case REJECTED -> new MySurveyResponse(survey.getId(), response.getId(), survey.getTitle(),
                    Status.NOT_ACCEPTED, response.getSubmittedAt(), 0, RejectionReason.SLOT_UNAVAILABLE, false);
            case IN_PROGRESS, EXPIRED -> new MySurveyResponse(survey.getId(), response.getId(), survey.getTitle(),
                    Status.IN_PROGRESS, null, 0, null, true);
        };
    }

    private static boolean isVisible(SurveyResponse response, SurveyRecruitment recruitment, Instant now) {
        SurveyResponseStatus status = response.statusAt(now);
        return status == SurveyResponseStatus.CONFIRMED || status == SurveyResponseStatus.REJECTED
                || recruitment.canCertify(response, status);
    }

    private static int responsePriority(SurveyResponseStatus status) {
        return switch (status) {
            case CONFIRMED -> 2;
            case IN_PROGRESS -> 1;
            case EXPIRED, REJECTED -> 0;
        };
    }

    private SurveySubmitResponse submissionResult(UUID userId, SurveyResponse response, long balance) {
        RejectionReason rejectionReason = response.getStatus() == SurveyResponseStatus.REJECTED
                ? RejectionReason.SLOT_UNAVAILABLE : null;
        long confirmedResponseCount = responseRepository.countByUser_UserIdAndStatus(userId, SurveyResponseStatus.CONFIRMED);
        return new SurveySubmitResponse(response.getId(), response.getStatus(), response.getSubmittedAt(),
                response.getPaidMinutes(), balance, rejectionReason, confirmedResponseCount);
    }

    private User requireActiveUser(UUID userId) {
        return validateActiveUser(userRepository.findById(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED)));
    }

    private User requireActiveUserForUpdate(UUID userId) {
        return validateActiveUser(userRepository.findByUserId(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED)));
    }

    private static User validateActiveUser(User user) {
        return switch (user.getStatus()) {
            case PENDING -> throw new ApiException(ErrorCode.PROFILE_REQUIRED);
            case SUSPENDED -> throw new ApiException(ErrorCode.ACCOUNT_SUSPENDED);
            case WITHDRAWN -> throw new ApiException(ErrorCode.ACCOUNT_WITHDRAWN);
            case ACTIVE -> user;
        };
    }

    private Optional<SurveyResponse> findOwnResponse(long surveyId, UUID userId, Instant now) {
        return responseRepository.findFirstBySurvey_IdAndUser_UserIdAndStatusOrderByIdDesc(
                        surveyId, userId, SurveyResponseStatus.CONFIRMED)
                .or(() -> responseRepository.findFirstBySurvey_IdAndUser_UserIdAndStatusAndExpiresAtAfterOrderByIdDesc(
                        surveyId, userId, SurveyResponseStatus.IN_PROGRESS, now))
                .or(() -> responseRepository.findFirstBySurvey_IdAndUser_UserIdOrderByIdDesc(surveyId, userId));
    }

    private static Action startAction(boolean ownSurvey, SurveyStatus status, boolean matched, long remaining,
            @Nullable OwnResponse response) {
        if (ownSurvey) {
            return Action.disabled(ActionReason.OWN_SURVEY);
        }
        if (response != null && response.status() == SurveyResponseStatus.CONFIRMED) {
            return Action.disabled(ActionReason.ALREADY_RESPONDED);
        }
        if (status != SurveyStatus.OPEN) {
            return Action.disabled(ActionReason.SURVEY_CLOSED);
        }
        if (!matched) {
            return Action.disabled(ActionReason.PROFILE_MISMATCH);
        }
        if (remaining == 0 && (response == null || response.status() != SurveyResponseStatus.IN_PROGRESS)) {
            return Action.disabled(ActionReason.NO_SLOT_AVAILABLE);
        }
        return Action.available();
    }

    private static Action certificationAction(SurveyRecruitment seats, Action startAction,
            @Nullable SurveyResponse response, @Nullable OwnResponse ownResponse) {
        if (startAction.reason() == ActionReason.OWN_SURVEY || startAction.reason() == ActionReason.ALREADY_RESPONDED
                || startAction.reason() == ActionReason.SIGNUP_BENEFIT_ALREADY_GRANTED) {
            return startAction;
        }
        if (response != null && ownResponse != null && seats.canCertify(response, ownResponse.status())) {
            return Action.available();
        }
        return startAction.enabled() ? new Action(true, ActionReason.START_REQUIRED) : startAction;
    }

    private boolean hasReceivedSignupBenefit(Survey survey, UUID userId) {
        return survey.getSurveyType() == SurveyType.SIGNUP_BENEFIT && helpTimeService.hasReceivedSignupBonus(userId);
    }

    private void requireSignupBenefitEligibility(Survey survey, UUID userId) {
        if (hasReceivedSignupBenefit(survey, userId)) {
            throw new ApiException(ErrorCode.SIGNUP_BENEFIT_ALREADY_GRANTED);
        }
    }
}
