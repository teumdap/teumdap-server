package com.formasiserver.domain.survey.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.auth.jwt.JwtProvider;
import com.formasiserver.domain.auth.repository.AuthTokenRedisRepository;
import com.formasiserver.domain.survey.dto.response.TodaySurveyRecommendationsResponse;
import com.formasiserver.domain.survey.dto.response.TodaySurveyRecommendationsResponse.Card;
import com.formasiserver.domain.survey.service.TodaySurveyRecommendationsService;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class TodaySurveyRecommendationsTest {

    private static final String PATH = "/api/v1/surveys/recommendations/today";
    private static final String HIDE_PATH = "/api/v1/surveys/{surveyId}/recommendation-hidden";
    private static final ZoneId KOREA_ZONE = ZoneId.of("Asia/Seoul");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JwtProvider jwtProvider;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private TodaySurveyRecommendationsService service;
    @MockitoBean
    private AuthTokenRedisRepository tokenRepository;

    @Test
    void requiresLoginAndCompletedOnboarding() throws Exception {
        mvc.perform(get(PATH)).andExpect(status().isUnauthorized());
        home(member("PENDING")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("PROFILE_REQUIRED"));
    }

    @Test
    void hideRequiresLoginAndCompletedOnboardingAndReturnsNotFoundForAMissingSurvey() throws Exception {
        long missing = Long.MAX_VALUE;
        mvc.perform(put(HIDE_PATH, missing)).andExpect(status().isUnauthorized());
        hide(member("PENDING"), missing).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("PROFILE_REQUIRED"));
        UUID viewer = member("ACTIVE");
        hide(viewer, missing).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        assertThat(hiddenCount(viewer, missing)).isZero();
        assertThat(ranks(viewer)).isEmpty();
    }

    @Test
    void hidingAGoalPromotesTheNextSavedSurveyAndAppendsAReplacement() throws Exception {
        UUID viewer = member("ACTIVE");
        UUID author = member("ACTIVE");
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            ids.add(survey(author, i == 1 ? 8 : 5));
        }
        long hidden = ids.get(1);
        home(viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.goalSurveys[1].surveyId").value(hidden))
                .andExpect(jsonPath("$.data.goalMinutes").value(18));

        Instant dayStart = LocalDate.now(KOREA_ZONE).atStartOfDay(KOREA_ZONE).toInstant();
        response(ids.getFirst(), viewer, "CONFIRMED", dayStart, 5);
        response(hidden, viewer, "CONFIRMED", dayStart, 8);
        home(viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.goalEarnedMinutes").value(13));

        String updated = hide(viewer, hidden).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.goalSurveys[0].surveyId").value(ids.getFirst()))
                .andExpect(jsonPath("$.data.goalSurveys[1].surveyId").value(ids.get(2)))
                .andExpect(jsonPath("$.data.goalSurveys[2].surveyId").value(ids.get(3)))
                .andExpect(jsonPath("$.data.moreSurveys[6].surveyId").value(ids.get(10)))
                .andExpect(jsonPath("$.data.goalMinutes").value(15))
                .andExpect(jsonPath("$.data.goalEarnedMinutes").value(5))
                .andExpect(jsonPath("$.data.todayEarnedMinutes").value(13))
                .andReturn().getResponse().getContentAsString();
        entityManager.flush();
        home(viewer).andExpect(content().json(updated));
        hide(viewer, hidden).andExpect(content().json(updated));
        assertThat(hiddenCount(viewer, hidden)).isOne();

        hide(viewer, ids.get(10)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.moreSurveys[6].surveyId").value(ids.get(11)));
        entityManager.flush();
        assertThat(ranks(viewer)).containsExactly(1L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 12L);
    }

    @Test
    void hiddenSurveyStaysOutOfTheNextDaysHomeAndRemainsAvailableElsewhere() throws Exception {
        LocalDate today = LocalDate.now(KOREA_ZONE);
        UUID viewer = member("ACTIVE");
        UUID otherViewer = member("ACTIVE");
        long surveyId = survey(member("ACTIVE"), 5);
        home(viewer).andExpect(jsonPath("$.data.goalSurveys[0].surveyId").value(surveyId));
        hide(viewer, surveyId).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.goalSurveys.length()").value(0))
                .andExpect(jsonPath("$.data.moreSurveys.length()").value(0))
                .andExpect(jsonPath("$.data.goalMinutes").value(0));
        entityManager.flush();

        // Seed the previous day's records so today's first read has to build a new list.
        jdbc.update("""
                INSERT INTO home_recommendation (user_id, rec_date, survey_id, rank) VALUES (?, ?, ?, 1)
                """, viewer, today.minusDays(1), surveyId);
        jdbc.update("""
                UPDATE survey_hidden SET created_at = created_at - interval '1 day',
                                         updated_at = updated_at - interval '1 day'
                WHERE user_id = ? AND survey_id = ?
                """, viewer, surveyId);

        home(viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recDate").value(today.toString()))
                .andExpect(jsonPath("$.data.goalSurveys.length()").value(0));
        home(otherViewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.goalSurveys[0].surveyId").value(surveyId));
        mvc.perform(get("/api/v1/surveys/{surveyId}", surveyId)
                .header(HttpHeaders.AUTHORIZATION, authorization(viewer))).andExpect(status().isOk());
        assertThat(ranks(viewer)).containsExactly(1L);
    }

    @Test
    void keepsOrderAndMovesTheNextStoredSurveyIntoTheGoalWhenOneCloses() throws Exception {
        UUID viewer = member("ACTIVE");
        UUID author = member("ACTIVE");
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            ids.add(survey(author, 5));
        }
        long first = ids.get(0);
        long closed = ids.get(1);
        long newGoal = ids.get(3);

        home(viewer).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.goalSurveys[1].surveyId").value(closed))
                .andExpect(jsonPath("$.data.moreSurveys[0].surveyId").value(newGoal))
                .andExpect(jsonPath("$.data.moreSurveys.length()").value(7));

        updateStatus(closed, "CLOSED");
        jdbc.update("""
                INSERT INTO survey_target_condition (survey_id, item, value, created_at, updated_at)
                VALUES (?, 'REGION', 'SEOUL', now(), now())
                """, ids.get(4));
        jdbc.update("UPDATE user_profile SET region = 'BUSAN' WHERE user_id = ?", viewer);
        jdbc.update("UPDATE survey SET min_age = 20 WHERE id = ?", ids.get(11));
        home(viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.goalSurveys[0].surveyId").value(first))
                .andExpect(jsonPath("$.data.goalSurveys[1].surveyId").value(ids.get(2)))
                .andExpect(jsonPath("$.data.goalSurveys[2].surveyId").value(newGoal))
                .andExpect(jsonPath("$.data.moreSurveys[5].surveyId").value(ids.get(11)))
                .andExpect(jsonPath("$.data.moreSurveys[6].surveyId").value(ids.get(10)));

        entityManager.flush();
        assertThat(ranks(viewer)).containsExactly(1L, 3L, 4L, 6L, 7L, 8L, 9L, 10L, 11L, 12L);
    }

    @Test
    void preservesTodayCompletionsAndCountsGoalEarningsSeparatelyFromAllEarnings() throws Exception {
        LocalDate today = LocalDate.now(KOREA_ZONE);
        Instant dayStart = today.atStartOfDay(KOREA_ZONE).toInstant();
        UUID viewer = member("ACTIVE");
        UUID author = member("ACTIVE");
        long first = survey(author, 5);
        for (int i = 0; i < 2; i++) {
            survey(author, 5);
        }
        long extra = survey(author, 5);
        for (int i = 0; i < 6; i++) {
            survey(author, 5);
        }
        long outside = survey(author, 8);
        long previousDay = survey(author, 9);
        long rejected = survey(author, 10);
        response(previousDay, viewer, "CONFIRMED", dayStart.minusSeconds(1), 9);
        response(rejected, viewer, "REJECTED", dayStart, 0);

        home(viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.todayEarnedMinutes").value(0))
                .andExpect(jsonPath("$.data.moreSurveys[0].surveyId").value(extra));

        response(first, viewer, "CONFIRMED", dayStart, 5);
        updateStatus(first, "GOAL_REACHED");
        response(extra, viewer, "CONFIRMED", dayStart, 5);
        response(outside, viewer, "CONFIRMED", dayStart, 8);
        jdbc.update("""
                INSERT INTO time_account (user_id, owner_type, balance, bonus_balance, created_at, updated_at)
                VALUES (?, 'USER', 18, 30, now(), now())
                """, viewer);

        home(viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recDate").value(today.toString()))
                .andExpect(jsonPath("$.data.goalSurveys[0].surveyId").value(first))
                .andExpect(jsonPath("$.data.goalSurveys[0].status").value("GOAL_REACHED"))
                .andExpect(jsonPath("$.data.goalSurveys[0].completed").value(true))
                .andExpect(jsonPath("$.data.moreSurveys.length()").value(6))
                .andExpect(jsonPath("$.data.goalMinutes").value(15))
                .andExpect(jsonPath("$.data.goalEarnedMinutes").value(5))
                .andExpect(jsonPath("$.data.todayEarnedMinutes").value(18))
                .andExpect(jsonPath("$.data.balanceMinutes").value(48));
        assertThat(ranks(viewer)).hasSize(10).endsWith(10L);
    }

    @ParameterizedTest
    @CsvSource({"0, 5, 0, 0", "2, 3, 2, 6", "6, 1, 5, 5", "6, 5, 3, 15"})
    void choosesGoalsForEmptyShortAndFullLists(int available, int minutes, int goalCount, int goalMinutes)
            throws Exception {
        UUID viewer = member("ACTIVE");
        UUID author = member("ACTIVE");
        for (int i = 0; i < available; i++) {
            survey(author, minutes);
        }

        home(viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.goalSurveys.length()").value(goalCount))
                .andExpect(jsonPath("$.data.goalMinutes").value(goalMinutes));
    }

    @Test
    void buildsTodayIndependentlyOfYesterdayAndTakesTheNextGoalEvenIfItOvershootsFifteenMinutes() throws Exception {
        LocalDate today = LocalDate.now(KOREA_ZONE);
        UUID viewer = member("ACTIVE");
        UUID author = member("ACTIVE");
        long first = survey(author, 3);
        survey(author, 3);
        survey(author, 3);
        long fourth = survey(author, 20);
        long last = survey(author, 3);
        jdbc.update("""
                INSERT INTO home_recommendation (user_id, rec_date, survey_id, rank)
                VALUES (?, ?, ?, 1)
                """, viewer, today.minusDays(1), last);

        home(viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recDate").value(today.toString()))
                .andExpect(jsonPath("$.data.goalSurveys[0].surveyId").value(first))
                .andExpect(jsonPath("$.data.goalSurveys[3].surveyId").value(fourth))
                .andExpect(jsonPath("$.data.goalSurveys.length()").value(4))
                .andExpect(jsonPath("$.data.goalMinutes").value(29));

        assertThat(ranks(viewer)).containsExactly(1L, 1L, 2L, 3L, 4L, 5L);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentFirstReadsReturnTheSameListAndPersistItOnce() throws Exception {
        UUID viewer = member("ACTIVE");
        UUID author = member("ACTIVE");
        try {
            List<Long> expected = new ArrayList<>();
            for (int i = 0; i < 10; i++) {
                expected.add(survey(author, 5));
            }
            CyclicBarrier barrier = new CyclicBarrier(2);
            try (var readers = Executors.newFixedThreadPool(2)) {
                var firstRead = readers.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return service.findToday(viewer);
                });
                var secondRead = readers.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return service.findToday(viewer);
                });
                TodaySurveyRecommendationsResponse first = firstRead.get(15, TimeUnit.SECONDS);
                assertThat(secondRead.get(15, TimeUnit.SECONDS)).isEqualTo(first);
                List<Long> actual = new ArrayList<>(first.goalSurveys().stream().map(Card::surveyId).toList());
                actual.addAll(first.moreSurveys().stream().map(Card::surveyId).toList());
                assertThat(actual).containsExactlyElementsOf(expected);
                assertThat(ranks(viewer)).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
            }
        } finally {
            jdbc.update("DELETE FROM home_recommendation WHERE user_id = ?", viewer);
            jdbc.update("DELETE FROM survey WHERE user_id = ?", author);
            jdbc.update("DELETE FROM user_profile WHERE user_id IN (?, ?)", viewer, author);
            jdbc.update("DELETE FROM users WHERE user_id IN (?, ?)", viewer, author);
        }
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentHidesAndHomeReadPersistOnlyOneHideAndOneReplacement() throws Exception {
        UUID viewer = member("ACTIVE");
        UUID author = member("ACTIVE");
        try {
            List<Long> ids = new ArrayList<>();
            for (int i = 0; i < 11; i++) {
                ids.add(survey(author, 5));
            }
            long hidden = ids.get(1);
            service.findToday(viewer);

            CyclicBarrier barrier = new CyclicBarrier(3);
            try (var requests = Executors.newFixedThreadPool(3)) {
                var firstHide = requests.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return service.hideRecommendation(viewer, hidden);
                });
                var secondHide = requests.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return service.hideRecommendation(viewer, hidden);
                });
                var homeRead = requests.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return service.findToday(viewer);
                });

                TodaySurveyRecommendationsResponse hiddenHome = firstHide.get(15, TimeUnit.SECONDS);
                assertThat(secondHide.get(15, TimeUnit.SECONDS)).isEqualTo(hiddenHome);
                assertThat(homeRead.get(15, TimeUnit.SECONDS).goalSurveys().get(1).surveyId())
                        .isIn(hidden, ids.get(2));
                assertThat(service.findToday(viewer)).isEqualTo(hiddenHome);
                assertThat(hiddenHome.goalSurveys()).extracting(Card::surveyId)
                        .containsExactly(ids.get(0), ids.get(2), ids.get(3));
                assertThat(hiddenHome.moreSurveys().getLast().surveyId()).isEqualTo(ids.getLast());
                assertThat(hiddenCount(viewer, hidden)).isOne();
                assertThat(ranks(viewer)).containsExactly(1L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L);
            }
        } finally {
            jdbc.update("DELETE FROM survey_hidden WHERE user_id = ?", viewer);
            jdbc.update("DELETE FROM home_recommendation WHERE user_id = ?", viewer);
            jdbc.update("DELETE FROM survey WHERE user_id = ?", author);
            jdbc.update("DELETE FROM user_profile WHERE user_id IN (?, ?)", viewer, author);
            jdbc.update("DELETE FROM users WHERE user_id IN (?, ?)", viewer, author);
        }
    }

    private ResultActions home(UUID viewer) throws Exception {
        entityManager.clear();
        return mvc.perform(get(PATH).header(HttpHeaders.AUTHORIZATION, authorization(viewer)));
    }

    private ResultActions hide(UUID viewer, long surveyId) throws Exception {
        entityManager.clear();
        return mvc.perform(put(HIDE_PATH, surveyId).header(HttpHeaders.AUTHORIZATION, authorization(viewer)));
    }

    private String authorization(UUID viewer) {
        return "Bearer " + jwtProvider.issueAccessToken(viewer).value();
    }

    private UUID member(String status) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (user_id, kakao_id, birth_date, role, status, created_at, updated_at)
                VALUES (?, ?, DATE '2000-01-01', 'USER', ?, now(), now())
                """, id, id.toString(), status);
        if (status.equals("ACTIVE")) {
            jdbc.update("""
                    INSERT INTO user_profile (user_id, gender, job, region, created_at, updated_at)
                    VALUES (?, 'FEMALE', 'EMPLOYEE', 'SEOUL', now(), now())
                    """, id);
        }
        return id;
    }

    private long survey(UUID author, int minutes) {
        return jdbc.queryForObject("""
                INSERT INTO survey (user_id, title, external_url, status, target_count, duration_minutes, pay_minutes,
                                    target_description, created_at, updated_at)
                VALUES (?, '업무 도구 조사', 'https://example.com/form', 'OPEN', 5, ?, ?, '업무 도구를 사용해 본 분',
                        now(), now()) RETURNING id
                """, Long.class, author, minutes, minutes);
    }

    private void response(long surveyId, UUID viewer, String status, Instant submittedAt, int paidMinutes) {
        OffsetDateTime submitted = submittedAt.atOffset(ZoneOffset.UTC);
        jdbc.update("""
                INSERT INTO survey_response (survey_id, user_id, status, started_at, expires_at, submitted_at,
                                             paid_minutes, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, now(), now())
                """, surveyId, viewer, status, submitted.minusMinutes(1), submitted.plusMinutes(5), submitted,
                paidMinutes);
    }

    private void updateStatus(long surveyId, String status) {
        jdbc.update("UPDATE survey SET status = ?, closed_at = now() WHERE id = ?", status, surveyId);
    }

    private List<Long> ranks(UUID viewer) {
        return jdbc.queryForList("""
                SELECT rank FROM home_recommendation WHERE user_id = ? ORDER BY rec_date, rank
                """, Long.class, viewer);
    }

    private long hiddenCount(UUID viewer, long surveyId) {
        return jdbc.queryForObject("SELECT count(*) FROM survey_hidden WHERE user_id = ? AND survey_id = ?",
                Long.class, viewer, surveyId);
    }
}
