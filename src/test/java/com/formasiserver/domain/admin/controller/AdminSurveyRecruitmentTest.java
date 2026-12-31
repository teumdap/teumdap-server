package com.formasiserver.domain.admin.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.admin.repository.AdminSurveyDurationMeasurementRepository;
import com.formasiserver.domain.admin.repository.AdminUserProgressRepository;
import com.formasiserver.domain.admin.service.AdminService;
import com.formasiserver.domain.helptime.repository.TimeAccountRepository;
import com.formasiserver.domain.helptime.repository.TimeTransactionRepository;
import com.formasiserver.domain.helptime.service.HelpTimeService;
import com.formasiserver.domain.notification.service.NotificationService;
import com.formasiserver.domain.survey.entity.PerceivedDuration;
import com.formasiserver.domain.survey.entity.Report;
import com.formasiserver.domain.survey.entity.ReportReason;
import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyResponse;
import com.formasiserver.domain.survey.entity.SurveyTargetCondition;
import com.formasiserver.domain.survey.entity.SurveyType;
import com.formasiserver.domain.survey.infra.SurveyScreenshotStorage;
import com.formasiserver.domain.survey.repository.ReportRepository;
import com.formasiserver.domain.survey.repository.SurveyRepository;
import com.formasiserver.domain.survey.repository.SurveyTargetConditionRepository;
import com.formasiserver.domain.survey.service.SurveyService;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = "LAUNCH_DATE=")
@AutoConfigureMockMvc
@Transactional
class AdminSurveyRecruitmentTest {

    private static final String URL = "/api/v1/admin/survey-recruitment";
    private static final String SUMMARY_URL = URL + "/summary";
    private static final ZoneId KOREA_ZONE = ZoneId.of("Asia/Seoul");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private AdminSurveyDurationMeasurementRepository measurementRepository;
    @Autowired
    private TimeAccountRepository timeAccountRepository;
    @Autowired
    private AdminService adminService;

    @AfterEach
    void resetLaunchDate() {
        adminService.setLaunchDate("");
    }

    @Test
    void validatesTheOptionalLaunchDateWhenStarting() {
        ApplicationContextRunner context = new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(RecruitmentPropertyBinding.class)
                .withBean(AdminService.class, () -> new AdminService(mock(ReportRepository.class),
                        mock(SurveyTargetConditionRepository.class), mock(UserRepository.class),
                        mock(SurveyScreenshotStorage.class), mock(HelpTimeService.class), mock(SurveyService.class),
                        mock(TimeAccountRepository.class), mock(TimeTransactionRepository.class),
                        mock(NotificationService.class), mock(SurveyRepository.class),
                        mock(AdminSurveyDurationMeasurementRepository.class), mock(AdminUserProgressRepository.class)));
        context.withPropertyValues("LAUNCH_DATE=").run(application ->
                assertThat(application.getBean(AdminService.class).getSurveyRecruitmentSummary().officialResult()).isNull());
        context.withPropertyValues("LAUNCH_DATE=2028-02-29").run(application ->
                assertThat(application.getBean(AdminService.class).getSurveyRecruitmentSummary().officialResult()).isNotNull());
        context.withPropertyValues("LAUNCH_DATE=2026-02-29").run(application ->
                assertThat(application.getStartupFailure())
                        .hasStackTraceContaining("LAUNCH_DATE must be a valid date in YYYY-MM-DD format."));
    }

    @EnableConfigurationProperties
    static class RecruitmentPropertyBinding {
    }

    @Test
    void hidesSummaryWhenLaunchDateIsMissingAndRequiresAdmin() throws Exception {
        mvc.perform(get(SUMMARY_URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(SUMMARY_URL).with(user("member").roles("USER"))).andExpect(status().isForbidden());
        summary()
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.officialResult").value(nullValue()))
                .andExpect(jsonPath("$.data.recruitmentRates").value(nullValue()));
    }

    @Test
    void summarizesFirst28DaysAndCountsResponsesAtEachDeadline() throws Exception {
        LocalDate launchDate = LocalDate.of(2025, 1, 1);
        adminService.setLaunchDate(launchDate.toString());
        Instant launchStart = launchDate.atStartOfDay(KOREA_ZONE).toInstant();
        Instant cohortEnd = launchStart.plus(Duration.ofDays(28));
        Instant endOfLastDay = cohortEnd.minus(1, ChronoUnit.MICROS);
        User owner = persistUser();
        Survey first = survey("첫날 등록", SurveyType.GENERAL, owner, 2, launchStart);
        Survey second = survey("5일 경계", SurveyType.GENERAL, owner, 2, launchStart);
        Survey third = survey("기한 뒤 달성", SurveyType.GENERAL, owner, 3, launchStart);
        Survey capped = survey("목표 초과", SurveyType.GENERAL, owner, 1, launchStart);
        Survey last = survey("마지막 날 등록", SurveyType.GENERAL, owner, 1, endOfLastDay);
        survey("출시 전", SurveyType.GENERAL, owner, 1, launchStart.minus(1, ChronoUnit.MICROS));
        survey("29일 경계", SurveyType.GENERAL, owner, 1, cohortEnd);
        survey("가입 시드", SurveyType.SIGNUP_BENEFIT, owner, 1, launchStart);
        survey("추가 시드", SurveyType.CIRCULATION_SEED, owner, 1, launchStart);
        Survey legacy = survey("최초 목표 없음", SurveyType.GENERAL, owner, 1, launchStart);
        jdbcTemplate.update("update survey set initial_target_count = null where id = ?", legacy.getId());

        Instant threeDays = launchStart.plus(Duration.ofDays(3));
        Instant fiveDays = launchStart.plus(Duration.ofDays(5));
        Instant sevenDays = launchStart.plus(Duration.ofDays(7));
        first.closeEarly(fiveDays);
        finish(first, threeDays, null, true);
        finish(first, sevenDays, null, true);
        finish(second, threeDays.plus(1, ChronoUnit.MICROS), null, true);
        finish(second, fiveDays, null, true);
        finish(third, threeDays, null, true);
        finish(third, threeDays, null, true);
        finish(third, fiveDays, null, false);
        finish(third, sevenDays.plus(1, ChronoUnit.MICROS), null, true);
        capped.increaseTarget(2);
        finish(capped, threeDays, null, true);
        finish(capped, threeDays, null, true);
        finish(last, endOfLastDay.plus(Duration.ofDays(7)), null, true);

        summary()
                .andExpect(jsonPath("$.data.officialResult.achievedCount").value(4))
                .andExpect(jsonPath("$.data.officialResult.eligibleCount").value(5))
                .andExpect(jsonPath("$.data.officialResult.percentage").value(80))
                .andExpect(jsonPath("$.data.officialResult.thresholdPercentage").value(80))
                .andExpect(jsonPath("$.data.officialResult.thresholdMet").value(true))
                .andExpect(jsonPath("$.data.recruitmentRates[*].days", contains(3, 5, 7)))
                .andExpect(jsonPath("$.data.recruitmentRates[*].sampleCount", contains(5, 5, 5)))
                .andExpect(jsonPath("$.data.recruitmentRates[0].averagePercentage").value(43.33))
                .andExpect(jsonPath("$.data.recruitmentRates[0].medianPercentage").value(50))
                .andExpect(jsonPath("$.data.recruitmentRates[1].averagePercentage").value(63.33))
                .andExpect(jsonPath("$.data.recruitmentRates[1].medianPercentage").value(66.67))
                .andExpect(jsonPath("$.data.recruitmentRates[2].averagePercentage").value(93.33))
                .andExpect(jsonPath("$.data.recruitmentRates[2].medianPercentage").value(100));
    }

    @Test
    void countsOnlyMaturedSurveysForEachMetricAndDistinguishesNoSampleFromZero() throws Exception {
        Instant now = Instant.now();
        adminService.setLaunchDate(now.atZone(KOREA_ZONE).toLocalDate().minusDays(12).toString());
        User owner = persistUser();
        survey("3일 미경과", SurveyType.GENERAL, owner, 1, now.minus(Duration.ofDays(2)));
        survey("3일 경과", SurveyType.GENERAL, owner, 1, now.minus(Duration.ofDays(4)));
        Survey fifthDay = survey("5일 경과", SurveyType.GENERAL, owner, 4, now.minus(Duration.ofDays(6)));
        finish(fifthDay, now.minus(Duration.ofDays(5)), null, true);

        summary()
                .andExpect(jsonPath("$.data.officialResult.eligibleCount").value(0))
                .andExpect(jsonPath("$.data.officialResult.percentage").value(nullValue()))
                .andExpect(jsonPath("$.data.officialResult.thresholdMet").value(nullValue()))
                .andExpect(jsonPath("$.data.recruitmentRates[*].sampleCount", contains(2, 1, 0)))
                .andExpect(jsonPath("$.data.recruitmentRates[0].averagePercentage").value(12.5))
                .andExpect(jsonPath("$.data.recruitmentRates[0].medianPercentage").value(12.5))
                .andExpect(jsonPath("$.data.recruitmentRates[2].medianPercentage").value(nullValue()));

        survey("7일 경과 · 확정 응답 없음", SurveyType.GENERAL, owner, 1, now.minus(Duration.ofDays(8)));
        summary()
                .andExpect(jsonPath("$.data.officialResult.eligibleCount").value(1))
                .andExpect(jsonPath("$.data.officialResult.percentage").value(0))
                .andExpect(jsonPath("$.data.officialResult.thresholdMet").value(false))
                .andExpect(jsonPath("$.data.recruitmentRates[2].averagePercentage").value(0));
    }

    @Test
    void returnsCurrentSlotCountsAndShowsLongPercentageAfterMeasurement() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant createdAt = now.minus(Duration.ofDays(2));
        User owner = persistUser();
        owner.changeNickname("Recruiter");
        Survey survey = survey("Recruit_일반", SurveyType.GENERAL, owner, 11, createdAt);
        survey("Recruit_가입 시드", SurveyType.SIGNUP_BENEFIT, owner, 20, createdAt);
        survey("Recruit_추가 시드", SurveyType.CIRCULATION_SEED, owner, 20, createdAt);
        survey("RecruitX검색 제외", SurveyType.GENERAL, owner, 20, createdAt);
        persist(SurveyTargetCondition.of(survey, "GENDER", "FEMALE"));

        SurveyResponse reclaimed = finish(survey, createdAt.plusSeconds(300), PerceivedDuration.MUCH_LONGER, true);
        Report report = Report.submit(reclaimed, ReportReason.NO_ANSWER, null, null, List.of());
        User reviewer = persistUser();
        report.reclaim(reviewer.getUserId(), now, null);
        persist(report);
        for (int index = 2; index <= 10; index++) {
            PerceivedDuration duration = index <= 3 ? PerceivedDuration.SLIGHTLY_LONGER : PerceivedDuration.ABOUT_THE_SAME;
            finish(survey, createdAt.plusSeconds(300L * index), duration, true);
        }
        finish(survey, createdAt.plusSeconds(500), PerceivedDuration.MUCH_LONGER, false);
        persist(SurveyResponse.start(survey, persistUser(), now.minusSeconds(30)));
        persist(SurveyResponse.start(survey, persistUser(), now.minusSeconds(1800)));
        SurveyResponse expired = SurveyResponse.start(survey, persistUser(), now.minusSeconds(1800));
        expired.release();
        persist(expired);
        survey.closeEarly(now.minusSeconds(10));

        list(" recruit_ ", false)
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.content[*].title", contains(survey.getTitle())))
                .andExpect(jsonPath("$.data.content[0].status").value("CLOSED"))
                .andExpect(jsonPath("$.data.content[0].externalUrl").value("https://example.com/form"))
                .andExpect(jsonPath("$.data.content[0].registrantNickname").value("Recruiter"))
                .andExpect(jsonPath("$.data.content[0].target.conditions.GENDER[0]").value("FEMALE"))
                .andExpect(jsonPath("$.data.content[0].hasReward").value(true))
                .andExpect(jsonPath("$.data.content[0].rewardDescription").value("상품권"))
                .andExpect(jsonPath("$.data.content[0].confirmedCount").value(10))
                .andExpect(jsonPath("$.data.content[0].inProgressCount").value(1))
                .andExpect(jsonPath("$.data.content[0].expiredCount").value(2))
                .andExpect(jsonPath("$.data.content[0].rejectedCount").value(1))
                .andExpect(jsonPath("$.data.content[0].timeToReach90Seconds").value(3000))
                .andExpect(jsonPath("$.data.content[0].longPercentage").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].longThresholdMet").value(false));

        measurementRepository.upsert(survey.getId(), reviewer.getUserId(), 8);
        reviewer.withdraw();
        list("RECRUITER", false)
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.content[1].longPercentage").value(30))
                .andExpect(jsonPath("$.data.content[1].longThresholdMet").value(true));
    }

    @Test
    void appliesMissedFilterAfterSevenDaysUsingFirstTargetAndInclusiveDeadline() throws Exception {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant old = now.minus(Duration.ofDays(8));
        Instant deadline = old.plus(Duration.ofDays(7));
        User owner = persistUser();
        owner.withdraw();
        Survey exact = survey("판정_기한에 달성", SurveyType.GENERAL, owner, 3, old);
        exact.closeEarly(deadline.minusSeconds(60));
        Survey early = survey("판정_어제 조기 마감", SurveyType.GENERAL, owner, 3, now.minus(Duration.ofDays(1)));
        early.closeEarly(now.minusSeconds(60));
        Survey late = survey("판정_기한 뒤 도달", SurveyType.GENERAL, owner, 3, old);
        late.closeEarly(old.plus(Duration.ofDays(2)));
        late.increaseTarget(5);
        Survey legacy = survey("판정_최초 목표 모름", SurveyType.GENERAL, owner, 3, old);
        Survey missed = survey("판정_오래전 조기 마감", SurveyType.GENERAL, owner, 3, old);
        missed.closeEarly(old.plus(Duration.ofDays(4)));

        for (Survey survey : List.of(exact, late, early, missed)) {
            Instant start = survey == early ? now.minus(Duration.ofDays(1)) : old;
            finish(survey, start.plusSeconds(900), null, true);
            finish(survey, start.plusSeconds(1200), null, true);
        }
        finish(exact, deadline, null, true);
        finish(late, deadline.plus(1, ChronoUnit.MICROS), null, true);
        finish(missed, old.plusSeconds(1500), null, false);
        entityManager.flush();
        jdbcTemplate.update("update survey set initial_target_count = null where id = ?", legacy.getId());

        list("판정_", false)
                .andExpect(jsonPath("$.data.content[*].title",
                        contains(early.getTitle(), missed.getTitle(), legacy.getTitle(), late.getTitle(), exact.getTitle())))
                .andExpect(jsonPath("$.data.content[0].status").value("CLOSED"))
                .andExpect(jsonPath("$.data.content[0].missedTarget").value(false))
                .andExpect(jsonPath("$.data.content[1].missedTarget").value(true))
                .andExpect(jsonPath("$.data.content[1].timeToReach90Seconds").value(nullValue()))
                .andExpect(jsonPath("$.data.content[2].initialTargetCount").value(nullValue()))
                .andExpect(jsonPath("$.data.content[2].missedTarget").value(false))
                .andExpect(jsonPath("$.data.content[2].confirmedCount").value(0))
                .andExpect(jsonPath("$.data.content[2].timeToReach90Seconds").value(nullValue()))
                .andExpect(jsonPath("$.data.content[3].missedTarget").value(true))
                .andExpect(jsonPath("$.data.content[3].initialTargetCount").value(3))
                .andExpect(jsonPath("$.data.content[3].targetCount").value(5))
                .andExpect(jsonPath("$.data.content[3].targetIncreased").value(true))
                .andExpect(jsonPath("$.data.content[3].status").value("OPEN"))
                .andExpect(jsonPath("$.data.content[3].timeToReach90Seconds").value(604800))
                .andExpect(jsonPath("$.data.content[4].status").value("CLOSED"))
                .andExpect(jsonPath("$.data.content[4].missedTarget").value(false))
                .andExpect(jsonPath("$.data.content[4].timeToReach90Seconds").value(604800));

        list("탈퇴한 사용자", true)
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.content[*].title", contains(missed.getTitle(), late.getTitle())))
                .andExpect(jsonPath("$.data.content[0].registrantNickname").value("탈퇴한 사용자"));
        mvc.perform(get(URL).with(user("admin").roles("ADMIN"))
                        .param("keyword", "판정_").param("missedOnly", "true").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.content[*].title", contains(missed.getTitle())));
        mvc.perform(get(URL).with(user("admin").roles("ADMIN"))
                        .param("keyword", "판정_").param("missedOnly", "true").param("size", "1").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.content[*].title", contains(late.getTitle())));
        list("검색 결과 없는 제목", true)
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.content").isEmpty());
    }

    @Test
    void requiresAdminAndValidPaging() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(user("member").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(user("admin").roles("ADMIN")).param("size", "0"))
                .andExpect(status().isBadRequest());
    }

    private ResultActions list(String keyword, boolean missedOnly) throws Exception {
        return mvc.perform(get(URL).with(user("admin").roles("ADMIN")).param("keyword", keyword)
                        .param("missedOnly", Boolean.toString(missedOnly)).param("all", "true").param("size", "1"))
                .andExpect(status().isOk());
    }

    private ResultActions summary() throws Exception {
        return mvc.perform(get(SUMMARY_URL).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk());
    }

    private Survey survey(String title, SurveyType type, User owner, int target, Instant createdAt) {
        User surveyOwner = type == SurveyType.GENERAL ? owner
                : timeAccountRepository.findForUpdateByOwnerType("BONUS_ISSUER").orElseThrow().getUser();
        Survey survey = persist(Survey.builder().user(surveyOwner).surveyType(type).title(title)
                .registeredBy(type == SurveyType.GENERAL ? null : owner.getUserId())
                .externalUrl("https://example.com/form").targetCount(target).durationMinutes(10)
                .targetDescription("대학생").minAge(19).rewardDescription("상품권").build());
        jdbcTemplate.update("update survey set created_at = ? where id = ?", Timestamp.from(createdAt), survey.getId());
        return survey;
    }

    private SurveyResponse finish(Survey survey, Instant submittedAt, @Nullable PerceivedDuration duration, boolean confirmed) {
        SurveyResponse response = SurveyResponse.start(survey, persistUser(), submittedAt.minusSeconds(180));
        response.finish(submittedAt, "test/screenshot.png", duration, confirmed);
        return persist(response);
    }

    private User persistUser() {
        return persist(User.of(UUID.randomUUID().toString()));
    }

    private <T> T persist(T entity) {
        entityManager.persist(entity);
        return entity;
    }
}
