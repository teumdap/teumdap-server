package com.formasiserver.domain.admin.service;

import com.formasiserver.domain.admin.dto.BlockedStage;
import com.formasiserver.domain.admin.dto.UserProgress;
import com.formasiserver.domain.admin.dto.request.AdminReportCancelRequest;
import com.formasiserver.domain.admin.dto.request.AdminReportDecisionRequest;
import com.formasiserver.domain.admin.dto.request.AdminReportFilter;
import com.formasiserver.domain.admin.dto.response.AdminHelpTimeSummaryResponse;
import com.formasiserver.domain.admin.dto.response.AdminHelpTimeTransactionListResponse;
import com.formasiserver.domain.admin.dto.response.AdminReportDecisionResponse;
import com.formasiserver.domain.admin.dto.response.AdminReportDetailResponse;
import com.formasiserver.domain.admin.dto.response.AdminReportDetailResponse.ImageAccess;
import com.formasiserver.domain.admin.dto.response.AdminReportDetailResponse.Processing;
import com.formasiserver.domain.admin.dto.response.AdminReportListResponse;
import com.formasiserver.domain.admin.dto.response.AdminReportListResponse.Counts;
import com.formasiserver.domain.admin.dto.response.AdminReportListResponse.Item;
import com.formasiserver.domain.admin.dto.response.AdminSurveyDurationListResponse;
import com.formasiserver.domain.admin.dto.response.AdminSurveyDurationListResponse.AdminColumn;
import com.formasiserver.domain.admin.dto.response.AdminSurveyDurationListResponse.AdminMeasurement;
import com.formasiserver.domain.admin.dto.response.AdminSurveyDurationListResponse.Distribution;
import com.formasiserver.domain.admin.dto.response.AdminSurveyRecruitmentListResponse;
import com.formasiserver.domain.admin.dto.response.AdminSurveyRecruitmentListResponse.Target;
import com.formasiserver.domain.admin.dto.response.AdminSurveyRecruitmentSummaryResponse;
import com.formasiserver.domain.admin.dto.response.AdminSurveyRecruitmentSummaryResponse.OfficialResult;
import com.formasiserver.domain.admin.dto.response.AdminSurveyRecruitmentSummaryResponse.RecruitmentRate;
import com.formasiserver.domain.admin.dto.response.AdminUserProgressListResponse;
import com.formasiserver.domain.admin.repository.AdminSurveyDurationMeasurementRepository;
import com.formasiserver.domain.admin.repository.AdminSurveyDurationMeasurementRepository.Measurement;
import com.formasiserver.domain.admin.repository.AdminUserProgressRepository;
import com.formasiserver.domain.admin.repository.AdminUserProgressRepository.ResponseProgress;
import com.formasiserver.domain.admin.repository.AdminUserProgressRepository.TimeActivity;
import com.formasiserver.domain.admin.repository.AdminUserProgressRepository.UserProgressRow;
import com.formasiserver.domain.helptime.repository.TimeAccountRepository;
import com.formasiserver.domain.helptime.repository.TimeAccountRepository.BalanceSummary;
import com.formasiserver.domain.helptime.repository.TimeTransactionQueryRepository.SystemMovement;
import com.formasiserver.domain.helptime.repository.TimeTransactionRepository;
import com.formasiserver.domain.helptime.service.HelpTimeService;
import com.formasiserver.domain.notification.service.NotificationService;
import com.formasiserver.domain.survey.entity.PerceivedDuration;
import com.formasiserver.domain.survey.entity.Report;
import com.formasiserver.domain.survey.entity.Report.Status;
import com.formasiserver.domain.survey.entity.ReportReason;
import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyResponse;
import com.formasiserver.domain.survey.entity.SurveyStatus;
import com.formasiserver.domain.survey.entity.SurveyTargetCondition;
import com.formasiserver.domain.survey.entity.SurveyType;
import com.formasiserver.domain.survey.infra.SurveyScreenshotStorage;
import com.formasiserver.domain.survey.infra.SurveyScreenshotStorage.SignedRead;
import com.formasiserver.domain.survey.repository.ReportRepository;
import com.formasiserver.domain.survey.repository.ReportRepository.StatusCount;
import com.formasiserver.domain.survey.repository.SurveyRepository;
import com.formasiserver.domain.survey.repository.SurveyRepository.DurationStats;
import com.formasiserver.domain.survey.repository.SurveyRepository.RecruitmentMilestones;
import com.formasiserver.domain.survey.repository.SurveyRepository.RecruitmentRow;
import com.formasiserver.domain.survey.repository.SurveyRepository.RecruitmentStats;
import com.formasiserver.domain.survey.repository.SurveyRepository.UserSurveyProgress;
import com.formasiserver.domain.survey.repository.SurveyTargetConditionRepository;
import com.formasiserver.domain.survey.service.SurveyService;
import com.formasiserver.domain.survey.utils.SurveyTargetMatcher;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.repository.UserRepository;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
@ConfigurationProperties("admin.recruitment")
public class AdminService {

    private static final Duration IMAGE_READ_TTL = Duration.ofMinutes(5);
    private static final Duration THREE_DAY_PERIOD = Duration.ofDays(3);
    private static final Duration FIVE_DAY_PERIOD = Duration.ofDays(5);
    private static final Duration RECRUITMENT_PERIOD = Duration.ofDays(7);
    private static final int LAUNCH_COHORT_DAYS = 28;
    private static final int OFFICIAL_THRESHOLD_PERCENTAGE = 80;
    private static final int SURVEY_ID_BATCH_SIZE = 10_000;
    private static final int USER_ID_BATCH_SIZE = 10_000;
    private static final ZoneId KOREA_ZONE = ZoneId.of("Asia/Seoul");
    private static final List<Status> COMPLETED_STATUSES = List.of(Status.RECLAIMED, Status.REJECTED, Status.CANCELED);

    private final ReportRepository reportRepository;
    private final SurveyTargetConditionRepository targetConditionRepository;
    private final UserRepository userRepository;
    private final SurveyScreenshotStorage screenshotStorage;
    private final HelpTimeService helpTimeService;
    private final SurveyService surveyService;
    private final TimeAccountRepository timeAccountRepository;
    private final TimeTransactionRepository timeTransactionRepository;
    private final NotificationService notificationService;
    private final SurveyRepository surveyRepository;
    private final AdminSurveyDurationMeasurementRepository measurementRepository;
    private final AdminUserProgressRepository userProgressRepository;
    private @Nullable LocalDate launchDate;

    public void setLaunchDate(String launchDate) {
        try {
            this.launchDate = launchDate.isEmpty() ? null : LocalDate.parse(launchDate);
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("LAUNCH_DATE must be a valid date in YYYY-MM-DD format.", exception);
        }
    }

    @Transactional(readOnly = true)
    public AdminSurveyDurationListResponse findSurveyDurations(UUID adminUserId, String keyword, boolean longOnly,
            Pageable pageable) {
        Slice<DurationStats> rows = surveyRepository.findDurationStats(
                keyword.strip(), longOnly, User.WITHDRAWN_DISPLAY_NAME, pageable);
        List<AdminColumn> columns = userRepository.findActiveAdminAccounts().stream()
                .map(admin -> new AdminColumn(admin.getUserId(), admin.getNickname(), admin.getUserId().equals(adminUserId)))
                .toList();
        Set<UUID> activeAdminIds = columns.stream().map(AdminColumn::adminUserId).collect(Collectors.toSet());
        Map<Long, List<Measurement>> measurementsBySurvey = measurementRepository
                .findBySurveyIds(rows.map(DurationStats::getSurveyId).getContent())
                .stream().collect(Collectors.groupingBy(Measurement::surveyId));
        List<AdminSurveyDurationListResponse.Item> content = rows.getContent().stream()
                .map(row -> toDurationItem(row, measurementsBySurvey.getOrDefault(row.getSurveyId(), List.of()), activeAdminIds))
                .toList();
        return new AdminSurveyDurationListResponse(content, rows.hasNext(), columns);
    }

    @Transactional
    public void saveSurveyDurationMeasurement(long surveyId, UUID adminUserId, int measuredMinutes) {
        if (measurementRepository.upsert(surveyId, adminUserId, measuredMinutes) == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminUserProgressListResponse listUserProgress(String keyword, boolean blockedOnly, Pageable pageable) {
        Instant now = Instant.now();
        Slice<UserProgress> rows = findUserProgress(keyword, blockedOnly, pageable);
        List<AdminUserProgressListResponse.Item> content = rows.getContent().stream()
                .map(user -> new AdminUserProgressListResponse.Item(user.userId(), user.status(), user.nickname(),
                        user.signedUpAt(), user.profileCreatedAt(), user.bonusGrantedAt(), user.firstConfirmedAt(),
                        user.firstSurveyAt(), user.firstReachedAt(), user.lastActivityAt(), user.balanceMinutes(),
                        user.confirmedCount(), user.surveyCount(), blockedStage(user), bonusRemainingDays(user, now)))
                .toList();
        return new AdminUserProgressListResponse(content, rows.hasNext());
    }

    @Transactional(readOnly = true)
    public Slice<UserProgress> findUserProgress(String keyword, boolean blockedOnly, Pageable pageable) {
        Slice<UserProgressRow> users = userProgressRepository.findUsers(keyword.strip(), blockedOnly, pageable);
        if (users.isEmpty()) {
            return new SliceImpl<>(List.of(), pageable, false);
        }

        List<UUID> userIds = users.getContent().stream().map(UserProgressRow::getUserId).toList();
        Map<UUID, ResponseProgress> responses = new HashMap<>();
        Map<UUID, UserSurveyProgress> surveys = new HashMap<>();
        Map<UUID, Instant> movements = new HashMap<>();
        for (int from = 0; from < userIds.size(); from += USER_ID_BATCH_SIZE) {
            List<UUID> batch = userIds.subList(from, Math.min(from + USER_ID_BATCH_SIZE, userIds.size()));
            for (ResponseProgress response : userProgressRepository.findResponseProgress(batch)) {
                responses.put(response.getUserId(), response);
            }
            for (UserSurveyProgress survey : surveyRepository.findUserSurveyProgress(batch)) {
                surveys.put(survey.getUserId(), survey);
            }
            for (TimeActivity movement : userProgressRepository.findTimeActivity(batch)) {
                movements.put(movement.getUserId(), movement.getLastMovementAt());
            }
        }

        return users.map(user -> toProgress(user, responses.get(user.getUserId()), surveys.get(user.getUserId()),
                movements.get(user.getUserId())));
    }

    private BlockedStage blockedStage(UserProgress user) {
        if (user.profileCreatedAt() == null) {
            return BlockedStage.PROFILE;
        }
        if (user.bonusGrantedAt() == null) {
            return BlockedStage.BONUS_SURVEY;
        }
        if (user.firstConfirmedAt() == null) {
            return BlockedStage.FIRST_RESPONSE;
        }
        if (user.firstSurveyAt() == null) {
            return BlockedStage.FIRST_SURVEY;
        }
        return user.firstReachedAt() == null ? BlockedStage.FIRST_SURVEY_ACHIEVEMENT : null;
    }

    static Integer bonusRemainingDays(UserProgress user, Instant now) {
        Instant grantedAt = user.bonusGrantedAt();
        Instant expiresAt = user.bonusExpiresAt();
        if (user.bonusBalanceMinutes() <= 0 || user.bonusReclaimedAt() != null || grantedAt == null
                || expiresAt == null || now.isBefore(grantedAt) || !now.isBefore(expiresAt)) {
            return null;
        }
        LocalDate today = now.atZone(KOREA_ZONE).toLocalDate();
        LocalDate expiryDate = expiresAt.atZone(KOREA_ZONE).toLocalDate();
        return Math.toIntExact(ChronoUnit.DAYS.between(today, expiryDate));
    }

    private UserProgress toProgress(UserProgressRow user, ResponseProgress response, UserSurveyProgress survey,
            Instant lastMovementAt) {
        Instant lastActivityAt = Stream.of(lastMovementAt, response == null ? null : response.getLastResponseActivityAt(),
                        survey == null ? null : survey.getLastSurveyAt())
                .filter(Objects::nonNull)
                .max(Comparator.naturalOrder())
                .orElse(null);

        return new UserProgress(user.getUserId(), user.getStatus(), user.getNickname(), user.getSignedUpAt(),
                user.getProfileCreatedAt(), user.getBonusGrantedAt(), response == null ? null : response.getFirstConfirmedAt(),
                survey == null ? null : survey.getFirstSurveyAt(), survey == null ? null : survey.getFirstReachedAt(),
                lastActivityAt, user.getBalanceMinutes(), response == null ? 0 : response.getConfirmedCount(),
                survey == null ? 0 : survey.getSurveyCount(), user.getBonusBalanceMinutes(), user.getBonusExpiresAt(),
                user.getBonusReclaimedAt());
    }

    @Transactional(readOnly = true)
    public AdminSurveyRecruitmentSummaryResponse getSurveyRecruitmentSummary() {
        if (launchDate == null) {
            return new AdminSurveyRecruitmentSummaryResponse(null, null);
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant launchStart = launchDate.atStartOfDay(KOREA_ZONE).toInstant();
        Instant cohortEnd = launchDate.plusDays(LAUNCH_COHORT_DAYS).atStartOfDay(KOREA_ZONE).toInstant();
        Instant threeDaysAgo = now.minus(THREE_DAY_PERIOD);
        Instant fiveDaysAgo = now.minus(FIVE_DAY_PERIOD);
        Instant sevenDaysAgo = now.minus(RECRUITMENT_PERIOD);
        List<RecruitmentMilestones> milestones = surveyRepository.findRecruitmentMilestones(launchStart, cohortEnd,
                threeDaysAgo, THREE_DAY_PERIOD.toNanos(), FIVE_DAY_PERIOD.toNanos(), RECRUITMENT_PERIOD.toNanos());
        List<RecruitmentMilestones> fiveDaySurveys = milestones.stream()
                .filter(survey -> !survey.getCreatedAt().isAfter(fiveDaysAgo))
                .toList();
        List<RecruitmentMilestones> sevenDaySurveys = fiveDaySurveys.stream()
                .filter(survey -> !survey.getCreatedAt().isAfter(sevenDaysAgo))
                .toList();

        long achieved = sevenDaySurveys.stream()
                .filter(survey -> survey.getSevenDayCount() * 10 >= survey.getInitialTargetCount() * 9L)
                .count();
        long eligible = sevenDaySurveys.size();
        Boolean thresholdMet = eligible == 0 ? null : achieved * 100 >= eligible * OFFICIAL_THRESHOLD_PERCENTAGE;
        OfficialResult officialResult = new OfficialResult(achieved, eligible, percentage(achieved, eligible),
                OFFICIAL_THRESHOLD_PERCENTAGE, thresholdMet);
        return new AdminSurveyRecruitmentSummaryResponse(officialResult, List.of(
                recruitmentRate(THREE_DAY_PERIOD, milestones, RecruitmentMilestones::getThreeDayCount),
                recruitmentRate(FIVE_DAY_PERIOD, fiveDaySurveys, RecruitmentMilestones::getFiveDayCount),
                recruitmentRate(RECRUITMENT_PERIOD, sevenDaySurveys, RecruitmentMilestones::getSevenDayCount)));
    }

    private RecruitmentRate recruitmentRate(Duration period, List<RecruitmentMilestones> surveys,
            ToLongFunction<RecruitmentMilestones> confirmedCount) {
        int days = Math.toIntExact(period.toDays());
        int sampleCount = surveys.size();
        if (sampleCount == 0) {
            return new RecruitmentRate(days, 0, null, null);
        }

        List<BigDecimal> percentages = surveys.stream().map(survey -> {
            int target = survey.getInitialTargetCount();
            long confirmed = Math.min(confirmedCount.applyAsLong(survey), target);
            return BigDecimal.valueOf(confirmed).scaleByPowerOfTen(2)
                    .divide(BigDecimal.valueOf(target), MathContext.DECIMAL128);
        }).sorted().toList();
        BigDecimal average = percentages.stream().reduce(BigDecimal.ZERO, BigDecimal::add)
                .divide(BigDecimal.valueOf(sampleCount), 2, RoundingMode.HALF_UP);
        BigDecimal median = percentages.get((sampleCount - 1) / 2).add(percentages.get(sampleCount / 2))
                .divide(BigDecimal.TWO, 2, RoundingMode.HALF_UP);
        return new RecruitmentRate(days, sampleCount, average, median);
    }

    @Transactional(readOnly = true)
    public AdminSurveyRecruitmentListResponse findSurveyRecruitment(String keyword, boolean missedOnly, Pageable pageable) {
        Instant now = Instant.now();
        Instant sevenDaysAgo = now.minus(RECRUITMENT_PERIOD);
        Slice<RecruitmentRow> rows = surveyRepository.findRecruitmentRows(
                keyword.strip(), missedOnly, User.WITHDRAWN_DISPLAY_NAME, sevenDaysAgo,
                RECRUITMENT_PERIOD.toNanos(), pageable);
        List<Long> surveyIds = rows.map(RecruitmentRow::getSurveyId).getContent();
        Map<Long, RecruitmentStats> statsBySurvey = new HashMap<>();
        Map<Long, List<SurveyTargetCondition>> conditionsBySurvey = new HashMap<>();
        for (int from = 0; from < surveyIds.size(); from += SURVEY_ID_BATCH_SIZE) {
            List<Long> batch = surveyIds.subList(from, Math.min(from + SURVEY_ID_BATCH_SIZE, surveyIds.size()));
            for (RecruitmentStats stats : surveyRepository.findRecruitmentStats(batch, now)) {
                statsBySurvey.put(stats.getSurveyId(), stats);
            }
            conditionsBySurvey.putAll(targetConditionRepository.findAllBySurvey_IdIn(batch).stream()
                    .collect(Collectors.groupingBy(condition -> condition.getSurvey().getId())));
        }
        List<AdminSurveyRecruitmentListResponse.Item> content = rows.getContent().stream()
                .map(row -> toRecruitmentItem(row, statsBySurvey.get(row.getSurveyId()),
                        conditionsBySurvey.getOrDefault(row.getSurveyId(), List.of()), sevenDaysAgo))
                .toList();
        return new AdminSurveyRecruitmentListResponse(content, rows.hasNext());
    }

    private AdminSurveyRecruitmentListResponse.Item toRecruitmentItem(RecruitmentRow row, RecruitmentStats stats,
            List<SurveyTargetCondition> conditions, Instant sevenDaysAgo) {
        Instant createdAt = row.getCreatedAt();
        Instant reachedAt = stats.getReachedAt();
        Instant closedAt = row.getClosedAt();
        Integer initialTarget = row.getInitialTargetCount();
        boolean missedTarget = initialTarget != null && !createdAt.isAfter(sevenDaysAgo)
                && (reachedAt == null || reachedAt.isAfter(createdAt.plus(RECRUITMENT_PERIOD)));
        Target target = new Target(row.getMinAge(), row.getMaxAge(), SurveyTargetMatcher.restrictedConditions(conditions),
                row.getTargetDescription());
        SurveyStatus status = row.getStatus() == SurveyStatus.OPEN && stats.getConfirmedCount() >= row.getTargetCount()
                ? SurveyStatus.GOAL_REACHED : row.getStatus();
        return new AdminSurveyRecruitmentListResponse.Item(row.getSurveyId(), row.getTitle(), row.getExternalUrl(),
                row.getRegistrantNickname(), createdAt.atZone(KOREA_ZONE).toOffsetDateTime(), status,
                row.getDurationMinutes(), target, initialTarget, row.getTargetCount(),
                initialTarget != null && row.getTargetCount() > initialTarget, stats.getConfirmedCount(),
                stats.getInProgressCount(), stats.getExpiredCount(), stats.getRejectedCount(),
                reachedAt == null ? null : Duration.between(createdAt, reachedAt).getSeconds(), missedTarget,
                closedAt == null ? null : closedAt.atZone(KOREA_ZONE).toOffsetDateTime(),
                StringUtils.hasText(row.getRewardDescription()), row.getRewardDescription(),
                stats.getReviewed() ? percentage(stats.getLongCount(), stats.getPerceivedCount()) : null,
                stats.getReviewed() && longThresholdMet(stats.getLongCount(), stats.getPerceivedCount()));
    }

    private AdminSurveyDurationListResponse.Item toDurationItem(DurationStats row, List<Measurement> measurements,
            Set<UUID> activeAdminIds) {
        long total = row.getPerceivedCount();
        long muchLonger = row.getMuchLonger();
        long slightlyLonger = row.getSlightlyLonger();
        List<Distribution> distribution = List.of(
                distribution(PerceivedDuration.MUCH_LONGER, muchLonger, total),
                distribution(PerceivedDuration.SLIGHTLY_LONGER, slightlyLonger, total),
                distribution(PerceivedDuration.ABOUT_THE_SAME, row.getAboutTheSame(), total),
                distribution(PerceivedDuration.SLIGHTLY_SHORTER, row.getSlightlyShorter(), total),
                distribution(PerceivedDuration.MUCH_SHORTER, row.getMuchShorter(), total),
                distribution(PerceivedDuration.UNSURE, row.getUnsure(), total));
        BigDecimal actualSeconds = row.getActualSeconds();
        long longCount = muchLonger + slightlyLonger;
        List<AdminMeasurement> activeMeasurements = measurements.stream()
                .filter(measurement -> activeAdminIds.contains(measurement.adminUserId()))
                .map(measurement -> new AdminMeasurement(measurement.adminUserId(), measurement.measuredMinutes()))
                .toList();
        boolean reviewed = !measurements.isEmpty();
        long measuredMinutes = measurements.stream().mapToLong(Measurement::measuredMinutes).sum();
        BigDecimal measuredAverage = reviewed
                ? BigDecimal.valueOf(measuredMinutes).divide(BigDecimal.valueOf(measurements.size()), 2, RoundingMode.HALF_UP)
                : null;
        return new AdminSurveyDurationListResponse.Item(row.getSurveyId(), row.getSurveyType(),
                row.getTitle(), row.getRegistrantNickname(), row.getDurationMinutes(),
                actualSeconds == null ? null : actualSeconds.divide(BigDecimal.valueOf(60), 2, RoundingMode.HALF_UP),
                total, distribution, percentage(longCount, total), longThresholdMet(longCount, total),
                activeMeasurements, measuredAverage, reviewed);
    }

    private Distribution distribution(PerceivedDuration duration, long count, long total) {
        return new Distribution(duration, count, percentage(count, total));
    }

    private boolean longThresholdMet(long count, long total) {
        return total > 0 && count * 10 >= total * 3;
    }

    private BigDecimal percentage(long count, long total) {
        return total == 0 ? null : BigDecimal.valueOf(count).scaleByPowerOfTen(2)
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }

    @Transactional(readOnly = true)
    public AdminHelpTimeSummaryResponse getHelpTimeSummary() {
        BalanceSummary summary = timeAccountRepository.summarizeBalances();
        Long systemBalanceMinutes = summary.getSystemBalanceMinutes();
        if (systemBalanceMinutes == null) {
            throw new ApiException(ErrorCode.INTERNAL_SERVER_ERROR);
        }
        long totalMinutes = summary.getTotalMinutes();
        return new AdminHelpTimeSummaryResponse(totalMinutes, systemBalanceMinutes, totalMinutes == 0);
    }

    @Transactional(readOnly = true)
    public AdminHelpTimeTransactionListResponse findHelpTimeTransactions(String keyword, Pageable pageable) {
        var movements = timeTransactionRepository.findSystemMovements(keyword.strip(), pageable);
        return new AdminHelpTimeTransactionListResponse(
                movements.getContent().stream().map(this::toHelpTimeItem).toList(), movements.hasNext());
    }

    private AdminHelpTimeTransactionListResponse.Item toHelpTimeItem(SystemMovement movement) {
        String system = movement.systemName() + "(시스템)";
        String counterparty = movement.counterpartyName();
        return new AdminHelpTimeTransactionListResponse.Item(
                movement.createdAt().atZone(KOREA_ZONE).toOffsetDateTime(), movement.type(),
                helpTimeTypeName(movement.type(), movement.surveyType()), movement.surveyType(),
                movement.systemIsSender() ? system : counterparty,
                movement.systemIsSender() ? counterparty : system, movement.minutes());
    }

    private String helpTimeTypeName(String type, SurveyType surveyType) {
        boolean seedSurvey = surveyType == SurveyType.SIGNUP_BENEFIT || surveyType == SurveyType.CIRCULATION_SEED;
        String generalSurveyRefund = surveyType == SurveyType.GENERAL ? "일반 설문의 만료된 혜택을 돌려받음" : null;
        return switch (type) {
            case "SIGNUP_BONUS_GRANTED" -> "신규 가입 혜택 지급";
            case "SIGNUP_BONUS_EXPIRED" -> "혜택 기간 만료로 사라짐";
            case "SURVEY_REGISTERED" -> seedSurvey ? "설문 등록으로 사용(시드 설문)" : null;
            case "SURVEY_CLOSE_REFUND" -> seedSurvey ? "시드 설문 마감으로 돌려받음" : generalSurveyRefund;
            case "SURVEY_SLOT_EXPIRED_REFUND" -> seedSurvey ? "시드 설문 슬롯 만료로 돌려받음" : generalSurveyRefund;
            case "SURVEY_RESPONSE_RECLAIMED" -> seedSurvey ? "시드 설문 응답 보상 회수" : null;
            case "SURVEY_REPORT_CANCELED" -> "이의 제기 인정으로 도움 시간 복구";
            default -> null;
        };
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminReportListResponse findReports(AdminReportFilter filter, String keyword, Pageable pageable) {
        List<Status> statuses = switch (filter) {
            case ALL -> List.of(Status.values());
            case PENDING_REVIEW -> List.of(Status.PENDING_REVIEW);
            case COMPLETED -> COMPLETED_STATUSES;
        };
        String searchTerm = keyword.strip();
        Slice<Item> reports = reportRepository.findForReview(statuses, searchTerm, pageable).map(this::toItem);
        return new AdminReportListResponse(reports.getContent(), reports.hasNext(), countReports(searchTerm));
    }

    @Transactional(readOnly = true)
    public AdminReportDetailResponse findDetail(long reportId) {
        Report report = reportRepository.findById(reportId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        SurveyResponse response = report.getSurveyResponse();
        Survey survey = response.getSurvey();
        Map<String, List<String>> targetConditions = SurveyTargetMatcher.restrictedConditions(
                targetConditionRepository.findAllBySurvey_Id(survey.getId()));
        List<ImageAccess> evidence = report.getEvidence().stream()
                .map(image -> signImage(image.getObjectKey()))
                .toList();
        String screenshotKey = response.getScreenshotKey();
        ImageAccess responseScreenshot = screenshotKey == null ? null : signImage(screenshotKey);

        return new AdminReportDetailResponse(toItem(report), response.getId(), response.getSubmittedAt(),
                survey.getDurationMinutes(), survey.getExternalUrl(), survey.getMinAge(), survey.getMaxAge(),
                targetConditions, survey.getTargetDescription(), survey.getRewardDescription(),
                response.getActualDurationSeconds(), report.getReasonOther(), report.getDetails(), evidence, responseScreenshot,
                report.getStatus() == Status.PENDING_REVIEW ? response.getPaidMinutes() : null,
                COMPLETED_STATUSES.contains(report.getStatus()) ? toProcessing(report) : null);
    }

    @Transactional
    public AdminReportDecisionResponse decideReport(long reportId, UUID adminId, AdminReportDecisionRequest request) {
        String explanation = request.explanation();
        if (request.decision() == AdminReportDecisionRequest.Decision.REJECT
                && explanation != null && !explanation.isBlank()) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }

        Report report = reportRepository.findForUpdateById(reportId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (report.getStatus() != Status.PENDING_REVIEW) {
            throw new ApiException(ErrorCode.REPORT_ALREADY_PROCESSED);
        }

        if (request.decision() == AdminReportDecisionRequest.Decision.RECLAIM) {
            reclaim(report, adminId, explanation == null || explanation.isBlank() ? null : explanation.strip());
        } else {
            report.reject(adminId, Instant.now().truncatedTo(ChronoUnit.MICROS));
        }
        notificationService.recordReportDecision(report);
        return new AdminReportDecisionResponse(reportId, report.getStatus(), toProcessing(report));
    }

    @Transactional
    public AdminReportDecisionResponse cancelReport(long reportId, UUID adminId, AdminReportCancelRequest request) {
        Report report = reportRepository.findForUpdateById(reportId)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND));
        if (report.getStatus() != Status.RECLAIMED) {
            throw new ApiException(ErrorCode.REPORT_NOT_CANCELABLE);
        }

        boolean debitReporter = request.fundingSource() == AdminReportCancelRequest.FundingSource.REPORTER_ACCOUNT;
        int reporterDebitedMinutes = helpTimeService.restoreReclaimedSurveyResponse(report.getSurveyResponse(), debitReporter);
        report.cancel(adminId, Instant.now().truncatedTo(ChronoUnit.MICROS), reporterDebitedMinutes);
        notificationService.recordReportCancellation(report);
        return new AdminReportDecisionResponse(reportId, report.getStatus(), toProcessing(report));
    }

    @Transactional
    public AdminReportDecisionResponse reclaimSeedResponse(long surveyId, long responseId, UUID adminId, String reason) {
        SurveyResponse response = surveyService.lockReportableSeedResponse(surveyId, responseId);
        String explanation = reason.strip();
        Report report = Report.submit(response, ReportReason.OTHER, explanation, null, List.of());
        reclaim(report, adminId, explanation);
        reportRepository.save(report);
        notificationService.recordReportDecision(report);
        return new AdminReportDecisionResponse(report.getId(), report.getStatus(), toProcessing(report));
    }

    private void reclaim(Report report, UUID adminId, String explanation) {
        helpTimeService.reclaimSurveyResponse(report.getSurveyResponse());
        report.reclaim(adminId, Instant.now().truncatedTo(ChronoUnit.MICROS), explanation);
    }

    private Counts countReports(String keyword) {
        long all = 0;
        long pendingReview = 0;
        long completed = 0;
        for (StatusCount count : reportRepository.countForReviewByStatus(keyword)) {
            all += count.getReportCount();
            if (count.getStatus() == Status.PENDING_REVIEW) {
                pendingReview = count.getReportCount();
            } else if (COMPLETED_STATUSES.contains(count.getStatus())) {
                completed += count.getReportCount();
            }
        }
        return new Counts(all, pendingReview, completed);
    }

    private Item toItem(Report report) {
        SurveyResponse response = report.getSurveyResponse();
        Survey survey = response.getSurvey();
        return new Item(report.getId(), report.getCreatedAt(), report.getStatus(), survey.getId(), survey.getTitle(),
                survey.getUser().historyNickname(), response.getUser().historyNickname(), report.getReason());
    }

    private Processing toProcessing(Report report) {
        Integer reclaimedMinutes = report.getReclaimedMinutes();
        UUID processedBy = report.getProcessedBy();
        String processedByNickname = processedBy == null ? null
                : userRepository.findById(processedBy).map(User::historyNickname).orElse(null);
        return new Processing(processedBy, processedByNickname, report.getProcessedAt(),
                reclaimedMinutes, report.getReclaimExplanation(), reclaimedMinutes != null,
                report.getCanceledBy(), report.getCanceledAt(), report.getReporterDebitedMinutes());
    }

    private ImageAccess signImage(String objectKey) {
        SignedRead signed = screenshotStorage.presignView(objectKey, IMAGE_READ_TTL);
        return new ImageAccess(signed.url(), signed.expiresAt());
    }
}
