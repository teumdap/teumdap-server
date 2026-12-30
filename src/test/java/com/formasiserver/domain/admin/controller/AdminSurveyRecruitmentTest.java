package com.formasiserver.domain.admin.controller;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.admin.repository.AdminSurveyDurationMeasurementRepository;
import com.formasiserver.domain.helptime.repository.TimeAccountRepository;
import com.formasiserver.domain.survey.entity.PerceivedDuration;
import com.formasiserver.domain.survey.entity.Report;
import com.formasiserver.domain.survey.entity.ReportReason;
import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyResponse;
import com.formasiserver.domain.survey.entity.SurveyTargetCondition;
import com.formasiserver.domain.survey.entity.SurveyType;
import com.formasiserver.domain.user.entity.User;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminSurveyRecruitmentTest {

    private static final String URL = "/api/v1/admin/survey-recruitment";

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
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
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
