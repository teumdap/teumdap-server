package com.formasiserver.domain.survey.controller;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.auth.jwt.JwtProvider;
import com.formasiserver.domain.auth.repository.AuthTokenRedisRepository;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SurveyDetailTest {

    private static final String EXPLORE = "/api/v1/surveys";
    private static final String DETAIL = "/api/v1/surveys/{surveyId}";
    private static final String MY_SURVEYS = "/api/v1/surveys/me";
    private static final String MY_RESPONSES = "/api/v1/surveys/me/responses";
    private static final String ME = "/api/v1/users/me";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JwtProvider jwtProvider;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private EntityManager entityManager;
    @MockitoBean
    private AuthTokenRedisRepository tokenRepository;

    @Test
    void prioritizesAnActiveSignupBenefitReservationEvenWhenTheSurveyIsFull() throws Exception {
        UUID viewer = member("ACTIVE", "SEOUL");
        UUID other = member("ACTIVE", null);
        long participating = seedSurvey("SIGNUP_BENEFIT", 1);
        long responseId = slot(participating, viewer, "IN_PROGRESS", 10);
        jdbcTemplate.update("UPDATE survey SET created_at = now() - interval '1 day' WHERE id = ?", participating);
        long latest = seedSurvey("SIGNUP_BENEFIT", 2);

        detail(participating, viewer).andExpect(jsonPath("$.data.recruitment.remainingCount").value(0))
                .andExpect(jsonPath("$.data.startAction.enabled").value(true));
        myList(ME, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.signupBenefitReceived").value(false))
                .andExpect(jsonPath("$.data.signupBenefitSurveyId").value(participating));

        jdbcTemplate.update("UPDATE survey_response SET expires_at = now() WHERE id = ?", responseId);
        slot(participating, other, "IN_PROGRESS", 10);
        detail(participating, viewer).andExpect(jsonPath("$.data.startAction.reason").value("NO_SLOT_AVAILABLE"));
        myList(ME, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.signupBenefitSurveyId").value(latest));
    }

    @Test
    void choosesTheNewestEligibleSignupBenefitSurveyWithIdAsTheTieBreaker() throws Exception {
        UUID viewer = member("ACTIVE", "SEOUL");
        UUID other = member("ACTIVE", null);
        long older = seedSurvey("SIGNUP_BENEFIT", 1);
        long lowerId = seedSurvey("SIGNUP_BENEFIT", 1);
        long higherId = seedSurvey("SIGNUP_BENEFIT", 1);
        long mismatch = seedSurvey("SIGNUP_BENEFIT", 1);
        condition(mismatch, "REGION", "BUSAN");
        long closed = seedSurvey("SIGNUP_BENEFIT", 1);
        slot(closed, viewer, "IN_PROGRESS", 10);
        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED', closed_at = now() WHERE id = ?", closed);
        long goalReached = seedSurvey("SIGNUP_BENEFIT", 1);
        slot(goalReached, other, "CONFIRMED", -1);
        long alreadyResponded = seedSurvey("SIGNUP_BENEFIT", 2);
        slot(alreadyResponded, viewer, "CONFIRMED", -1);
        seedSurvey("CIRCULATION_SEED", 1);
        survey(other, 1);
        jdbcTemplate.update("UPDATE survey SET created_at = now() - interval '1 day' WHERE id = ?", older);

        myList(ME, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.signupBenefitSurveyId").value(higherId));

        slot(lowerId, other, "IN_PROGRESS", 10);
        slot(higherId, other, "IN_PROGRESS", 10);
        slot(older, other, "IN_PROGRESS", 10);
        myList(ME, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.signupBenefitSurveyId").value(nullValue()));
    }

    @Test
    void returnsNoSignupBenefitSurveyAfterPaymentOrBeforeOnboarding() throws Exception {
        UUID recipient = member("ACTIVE", null);
        UUID pending = member("PENDING", null);
        seedSurvey("SIGNUP_BENEFIT", 1);
        jdbcTemplate.update("""
                INSERT INTO signup_bonus (user_id, granted_minutes, granted_at, expires_at, created_at, updated_at)
                VALUES (?, 15, now() - interval '8 days', now() - interval '1 day', now(), now())
                """, recipient);

        myList(ME, recipient).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.signupBenefitReceived").value(true))
                .andExpect(jsonPath("$.data.signupBenefitSurveyId").value(nullValue()));
        myList(ME, pending).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.signupBenefitReceived").value(false))
                .andExpect(jsonPath("$.data.signupBenefitSurveyId").value(nullValue()));
    }

    @Test
    void exploresOpenSurveysPastFullCandidatesAndContinuesAfterTheAnchorCloses() throws Exception {
        UUID viewer = member("ACTIVE", null);
        UUID other = member("ACTIVE", null);
        long next = survey(other, 2);
        long first = survey(viewer, 2);
        long closed = survey(other, 2);
        long goalReached = survey(other, 2);
        long staleGoalOne = survey(other, 1);
        long staleGoalTwo = survey(other, 1);
        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED' WHERE id = ?", closed);
        jdbcTemplate.update("UPDATE survey SET status = 'GOAL_REACHED' WHERE id = ?", goalReached);
        slot(staleGoalOne, viewer, "CONFIRMED", -1);
        slot(staleGoalTwo, viewer, "CONFIRMED", -1);
        slot(first, other, "CONFIRMED", -1);
        slot(first, other, "IN_PROGRESS", 5);
        slot(first, other, "IN_PROGRESS", -1);
        condition(first, "REGION", "SEOUL");
        jdbcTemplate.update("UPDATE survey SET reward_description = '상품권' WHERE id = ?", first);

        String body = myList(EXPLORE + "?size=1", viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].surveyId").value(first))
                .andExpect(jsonPath("$.data.content[0].targetConditions.REGION[0]").value("SEOUL"))
                .andExpect(jsonPath("$.data.content[0].hasReward").value(true))
                .andExpect(jsonPath("$.data.content[0].recruitment.confirmedCount").value(1))
                .andExpect(jsonPath("$.data.content[0].recruitment.inProgressCount").value(1))
                .andExpect(jsonPath("$.data.content[0].recruitment.remainingCount").value(0))
                .andExpect(jsonPath("$.data.pageInfo.size").value(1))
                .andExpect(jsonPath("$.data.pageInfo.numberOfElements").value(1))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(true))
                .andExpect(jsonPath("$.data.sort.sorted").value(true))
                .andExpect(jsonPath("$.data.sort.sortCriteria").value("NEWEST"))
                .andExpect(jsonPath("$.data.sort.sortOrder").value("DESC"))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(body, "$.data.pageInfo.nextCursor");

        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED' WHERE id = ?", first);
        myList(EXPLORE + "?size=1&cursor=" + cursor, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].surveyId").value(next))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.pageInfo.nextCursor").value(nullValue()));
    }

    @Test
    void marksCardsOnlyForAuthorsWithConfirmedResponsesToTheViewersSurveys() throws Exception {
        UUID viewer = member("ACTIVE", null);
        UUID confirmedAuthor = member("ACTIVE", null);
        UUID rejectedAuthor = member("ACTIVE", null);
        UUID otherAuthor = member("ACTIVE", null);
        long mySurvey = survey(viewer, 3);
        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED' WHERE id = ?", mySurvey);
        long anotherOwnersSurvey = survey(confirmedAuthor, 3);
        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED' WHERE id = ?", anotherOwnersSurvey);
        slot(mySurvey, confirmedAuthor, "CONFIRMED", -1);
        slot(mySurvey, rejectedAuthor, "REJECTED", -1);
        slot(mySurvey, otherAuthor, "IN_PROGRESS", 5);
        slot(anotherOwnersSurvey, otherAuthor, "CONFIRMED", -1);

        long other = survey(otherAuthor, 3);
        long rejected = survey(rejectedAuthor, 3);
        long first = survey(confirmedAuthor, 3);
        long second = survey(confirmedAuthor, 3);

        myList(EXPLORE, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(4))
                .andExpect(jsonPath("$.data.content[0].surveyId").value(second))
                .andExpect(jsonPath("$.data.content[0].answeredMySurvey").value(true))
                .andExpect(jsonPath("$.data.content[1].surveyId").value(first))
                .andExpect(jsonPath("$.data.content[1].answeredMySurvey").value(true))
                .andExpect(jsonPath("$.data.content[2].surveyId").value(rejected))
                .andExpect(jsonPath("$.data.content[2].answeredMySurvey").value(false))
                .andExpect(jsonPath("$.data.content[3].surveyId").value(other))
                .andExpect(jsonPath("$.data.content[3].answeredMySurvey").value(false));
    }

    @Test
    void validatesExploreAccessAndPagination() throws Exception {
        mvc.perform(get(EXPLORE)).andExpect(status().isUnauthorized());
        myList(EXPLORE, member("PENDING", null)).andExpect(status().isForbidden());
        UUID active = member("ACTIVE", null);
        myList(EXPLORE, active).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo.size").value(20))
                .andExpect(jsonPath("$.data.pageInfo.numberOfElements").value(0))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false));
        myList(EXPLORE + "?size=51", active).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        myList(EXPLORE + "?cursor=broken", active).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        for (String invalid : List.of("duration=UNKNOWN", "sort=UNKNOWN", "excludeParticipated=UNKNOWN")) {
            myList(EXPLORE + "?" + invalid, active).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        }
    }

    @Test
    void exploresAllSortsAcrossTimestampAndDurationTies() throws Exception {
        UUID viewer = member("ACTIVE", null);
        long olderFive = survey(viewer, 3);
        long newerFive = survey(viewer, 3);
        long tiedFive = survey(viewer, 3);
        long newestThree = survey(viewer, 3);
        jdbcTemplate.update("UPDATE survey SET created_at = now() - interval '1 day' WHERE id = ?", olderFive);
        jdbcTemplate.update("UPDATE survey SET duration_minutes = 3 WHERE id = ?", newestThree);

        assertExplorePages(viewer, "sort=NEWEST", "NEWEST", "DESC", newestThree, tiedFive, newerFive, olderFive);
        assertExplorePages(viewer, "sort=OLDEST", "OLDEST", "ASC", olderFive, newerFive, tiedFive, newestThree);
        assertExplorePages(viewer, "sort=SHORTEST", "SHORTEST", "ASC", newestThree, tiedFive, newerFive, olderFive);
        String longestCursor = assertExplorePages(viewer, "sort=LONGEST", "LONGEST", "DESC",
                tiedFive, newerFive, olderFive, newestThree);

        myList(EXPLORE + "?sort=SHORTEST&cursor=" + longestCursor, viewer)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
    }

    @Test
    void filtersDurationBoundariesAndMyConfirmedResponsesBeforePaging() throws Exception {
        UUID viewer = member("ACTIVE", null);
        UUID owner = member("ACTIVE", null);
        long three = survey(owner, 3);
        long five = survey(owner, 3);
        long ten = survey(owner, 3);
        long fifteen = survey(owner, 3);
        long sixteen = survey(owner, 3);
        long rejected = survey(owner, 1);
        long confirmed = survey(owner, 3);
        jdbcTemplate.update("UPDATE survey SET duration_minutes = 3 WHERE id = ?", three);
        jdbcTemplate.update("UPDATE survey SET duration_minutes = 10 WHERE id = ?", ten);
        jdbcTemplate.update("UPDATE survey SET duration_minutes = 15 WHERE id = ?", fifteen);
        jdbcTemplate.update("UPDATE survey SET duration_minutes = 16 WHERE id = ?", sixteen);
        long rejectedSlot = slot(rejected, viewer, "REJECTED", -1);
        long confirmedSlot = slot(confirmed, viewer, "CONFIRMED", -1);
        long otherSlot = slot(five, owner, "CONFIRMED", -1);
        jdbcTemplate.update("UPDATE survey_response SET submitted_at = now() WHERE id IN (?, ?, ?)",
                rejectedSlot, confirmedSlot, otherSlot);
        slot(five, viewer, "IN_PROGRESS", 5);
        slot(three, viewer, "EXPIRED", -1);

        assertExplorePages(viewer, "duration=UP_TO_5", "NEWEST", "DESC", confirmed, rejected, five, three);
        assertExplorePages(viewer, "duration=UP_TO_5&sort=LONGEST&excludeParticipated=true", "LONGEST", "DESC",
                rejected, five, three);
        assertExplorePages(viewer, "duration=UP_TO_3", "NEWEST", "DESC", three);
        assertExplorePages(viewer, "duration=UP_TO_10&excludeParticipated=true", "NEWEST", "DESC",
                rejected, ten, five, three);
        assertExplorePages(viewer, "duration=UP_TO_15&excludeParticipated=true", "NEWEST", "DESC",
                rejected, fifteen, ten, five, three);
        assertExplorePages(viewer, "duration=AT_LEAST_15", "NEWEST", "DESC", sixteen, fifteen);

        detail(rejected, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myResponse.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.recruitment.confirmedCount").value(0))
                .andExpect(jsonPath("$.data.recruitment.remainingCount").value(1))
                .andExpect(jsonPath("$.data.startAction.enabled").value(true));
    }

    @Test
    void filtersProfileMismatchesWithOtherExploreFilters() throws Exception {
        UUID viewer = member("ACTIVE", null);
        UUID owner = member("ACTIVE", null);
        long unrestricted = survey(owner, 3);
        long matches = survey(owner, 3);
        long regionMismatch = survey(owner, 3);
        long ageMismatch = survey(owner, 3);
        long alreadyParticipated = survey(owner, 3);
        long tooLong = survey(owner, 3);
        condition(matches, "FIELD", "LAW");
        condition(matches, "FIELD", "DESIGN");
        condition(matches, "REGION", "SEOUL");
        condition(regionMismatch, "FIELD", "DESIGN");
        condition(regionMismatch, "REGION", "BUSAN");
        jdbcTemplate.update("INSERT INTO user_profile_fields (user_id, field, created_at, updated_at) "
                + "VALUES (?, 'DESIGN', now(), now())", viewer);
        jdbcTemplate.update("UPDATE survey SET min_age = 100 WHERE id = ?", ageMismatch);
        jdbcTemplate.update("UPDATE survey SET duration_minutes = 10 WHERE id = ?", tooLong);
        slot(alreadyParticipated, viewer, "CONFIRMED", -1);

        String filters = "duration=UP_TO_5&sort=SHORTEST&excludeParticipated=true";
        assertExplorePages(viewer, filters, "SHORTEST", "ASC", ageMismatch, regionMismatch, matches, unrestricted);
        String withProfile = filters + "&excludeProfileMismatch=true";
        assertExplorePages(viewer, withProfile, "SHORTEST", "ASC", regionMismatch, matches, unrestricted);

        jdbcTemplate.update("UPDATE user_profile SET region = 'SEOUL' WHERE user_id = ?", viewer);
        assertExplorePages(viewer, withProfile, "SHORTEST", "ASC", matches, unrestricted);

        jdbcTemplate.update("UPDATE user_profile SET region = 'BUSAN' WHERE user_id = ?", viewer);
        assertExplorePages(viewer, withProfile, "SHORTEST", "ASC", regionMismatch, unrestricted);

        jdbcTemplate.update("UPDATE survey SET min_age = 100 WHERE id = ?", unrestricted);
        jdbcTemplate.update("UPDATE user_profile SET region = 'DAEGU' WHERE user_id = ?", viewer);
        myList(EXPLORE + "?size=1&" + withProfile, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.pageInfo.nextCursor").value(nullValue()));
    }

    @Test
    void continuesProfileSearchAfterAnEmptyOrPartialPageAtTheScanLimit() throws Exception {
        UUID viewer = member("ACTIVE", null);
        UUID owner = member("ACTIVE", null);
        long olderMatch = survey(owner, 3);
        jdbcTemplate.update("""
                INSERT INTO survey (user_id, title, external_url, status, target_count, duration_minutes, pay_minutes,
                    min_age, created_at, updated_at)
                SELECT ?, '대상 불일치', 'https://example.com/form', 'OPEN', 3, 5, 5, 100, now(), now()
                FROM generate_series(1, 500)
                """, owner);
        String url = EXPLORE + "?size=2&sort=SHORTEST&excludeProfileMismatch=true";

        ResultActions emptyPage = myList(url, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(true));
        String emptyPageCursor = JsonPath.read(emptyPage.andReturn().getResponse().getContentAsString(),
                "$.data.pageInfo.nextCursor");
        myList(url + "&cursor=" + emptyPageCursor, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].surveyId").value(olderMatch))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false));

        long newerMatch = survey(owner, 3);
        ResultActions partialPage = myList(url, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].surveyId").value(newerMatch))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(true));
        String partialPageCursor = JsonPath.read(partialPage.andReturn().getResponse().getContentAsString(),
                "$.data.pageInfo.nextCursor");
        myList(url + "&cursor=" + partialPageCursor, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].surveyId").value(olderMatch))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false));

        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED' WHERE id IN (?, ?)", olderMatch, newerMatch);
        myList(url, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.pageInfo.nextCursor").value(nullValue()));
    }

    @Test
    void readsExistingSurveyAndMatchesAnyValueWithinEachCondition() throws Exception {
        long surveyId = survey(member("ACTIVE", null), 3);
        UUID viewer = member("ACTIVE", null);
        jdbcTemplate.update("INSERT INTO user_profile_fields (user_id, field, created_at, updated_at) "
                + "VALUES (?, 'DESIGN', now(), now()), (?, 'SOFTWARE_DEVELOPMENT', now(), now())", viewer, viewer);
        condition(surveyId, "FIELD", "LAW");
        condition(surveyId, "FIELD", "DESIGN");
        condition(surveyId, "REGION", "SEOUL");
        condition(surveyId, "GENDER", "MALE");
        condition(surveyId, "GENDER", "FEMALE");

        detail(surveyId, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("업무 도구 조사"))
                .andExpect(jsonPath("$.data.createdAt").isString())
                .andExpect(jsonPath("$.data.durationMinutes").value(5))
                .andExpect(jsonPath("$.data.payMinutes").value(5))
                .andExpect(jsonPath("$.data.targetDescription").value("업무 도구를 사용해 본 분"))
                .andExpect(jsonPath("$.data.externalUrl").doesNotExist())
                .andExpect(jsonPath("$.data.targetConditions.FIELD[0]").value("DESIGN"))
                .andExpect(jsonPath("$.data.targetConditions.GENDER").doesNotExist())
                .andExpect(jsonPath("$.data.recruitment.remainingCount").value(3))
                .andExpect(jsonPath("$.data.profileMatched").value(true))
                .andExpect(jsonPath("$.data.profileMismatches").isMap())
                .andExpect(jsonPath("$.data.profileMismatches").isEmpty())
                .andExpect(jsonPath("$.data.startAction.enabled").value(true))
                .andExpect(jsonPath("$.data.certificationAction.enabled").value(true))
                .andExpect(jsonPath("$.data.certificationAction.reason").value("START_REQUIRED"));

        jdbcTemplate.update("UPDATE user_profile SET region = 'BUSAN' WHERE user_id = ?", viewer);
        detail(surveyId, viewer).andExpect(jsonPath("$.data.profileMatched").value(false))
                .andExpect(jsonPath("$.data.profileMismatches.REGION[0]").value("BUSAN"))
                .andExpect(jsonPath("$.data.profileMismatches.FIELD").doesNotExist())
                .andExpect(jsonPath("$.data.startAction.reason").value("PROFILE_MISMATCH"));

        jdbcTemplate.update("DELETE FROM survey_target_condition WHERE survey_id = ? AND item = 'FIELD' AND value = 'DESIGN'",
                surveyId);
        jdbcTemplate.update("UPDATE survey SET min_age = 100 WHERE id = ?", surveyId);
        String age = Integer.toString(LocalDate.now(ZoneId.of("Asia/Seoul")).getYear() - 2000);
        detail(surveyId, viewer).andExpect(jsonPath("$.data.profileMatched").value(false))
                .andExpect(jsonPath("$.data.profileMismatches.AGE[0]").value(age))
                .andExpect(jsonPath("$.data.profileMismatches.REGION[0]").value("BUSAN"))
                .andExpect(jsonPath("$.data.profileMismatches.FIELD", containsInAnyOrder("DESIGN", "SOFTWARE_DEVELOPMENT")));
    }

    @Test
    void countsOnlyValidSlotsAndRetainsActionsForTheCurrentParticipant() throws Exception {
        long surveyId = survey(member("ACTIVE", null), 2);
        UUID viewer = member("ACTIVE", null);
        UUID other = member("ACTIVE", null);
        slot(surveyId, viewer, "IN_PROGRESS", -1);
        slot(surveyId, other, "CONFIRMED", -1);
        slot(surveyId, other, "IN_PROGRESS", -1);

        detail(surveyId, viewer).andExpect(jsonPath("$.data.recruitment.inProgressCount").value(0))
                .andExpect(jsonPath("$.data.recruitment.remainingCount").value(1))
                .andExpect(jsonPath("$.data.myResponse.status").value("EXPIRED"));

        long current = slot(surveyId, viewer, "IN_PROGRESS", 5);
        detail(surveyId, viewer).andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.recruitment.confirmedCount").value(1))
                .andExpect(jsonPath("$.data.recruitment.inProgressCount").value(1))
                .andExpect(jsonPath("$.data.recruitment.remainingCount").value(0))
                .andExpect(jsonPath("$.data.myResponse.responseId").value(current))
                .andExpect(jsonPath("$.data.startAction.enabled").value(true))
                .andExpect(jsonPath("$.data.certificationAction.enabled").value(true));
        detail(surveyId, member("ACTIVE", null))
                .andExpect(jsonPath("$.data.startAction.reason").value("NO_SLOT_AVAILABLE"));

        jdbcTemplate.update("UPDATE survey_response SET status = 'CONFIRMED' WHERE id = ?", current);
        slot(surveyId, viewer, "IN_PROGRESS", -1);
        detail(surveyId, viewer).andExpect(jsonPath("$.data.status").value("GOAL_REACHED"))
                .andExpect(jsonPath("$.data.myResponse.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.startAction.reason").value("ALREADY_RESPONDED"))
                .andExpect(jsonPath("$.data.certificationAction.reason").value("ALREADY_RESPONDED"));
    }

    @Test
    void allowsCertificationForAValidSlotAcquiredBeforeEarlyClose() throws Exception {
        UUID owner = member("ACTIVE", null);
        long surveyId = survey(owner, 3);
        UUID viewer = member("ACTIVE", "BUSAN");
        condition(surveyId, "REGION", "SEOUL");
        long responseId = slot(surveyId, viewer, "IN_PROGRESS", 5);
        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED', closed_at = now() WHERE id = ?", surveyId);

        detail(surveyId, viewer).andExpect(jsonPath("$.data.profileMatched").value(false))
                .andExpect(jsonPath("$.data.recruitment.remainingCount").value(0))
                .andExpect(jsonPath("$.data.startAction.reason").value("SURVEY_CLOSED"))
                .andExpect(jsonPath("$.data.certificationAction.enabled").value(true));
        detail(surveyId, owner).andExpect(jsonPath("$.data.startAction.reason").value("OWN_SURVEY"));

        jdbcTemplate.update("UPDATE survey_response SET expires_at = now() WHERE id = ?", responseId);
        detail(surveyId, viewer).andExpect(jsonPath("$.data.myResponse.status").value("EXPIRED"))
                .andExpect(jsonPath("$.data.certificationAction.enabled").value(false));
    }

    @Test
    void requiresAuthenticationAndAnActiveProfile() throws Exception {
        mvc.perform(get(DETAIL, 1)).andExpect(status().isUnauthorized());
        detail(1, member("PENDING", null)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("PROFILE_REQUIRED"));
        detail(Long.MAX_VALUE, member("ACTIVE", null)).andExpect(status().isNotFound());
    }

    @Test
    void listsOnlyOwnSurveysWithSeparateRecruitmentCounts() throws Exception {
        UUID owner = member("ACTIVE", null);
        UUID other = member("ACTIVE", null);
        long open = survey(owner, 2);
        long closed = survey(owner, 3);
        survey(other, 1);
        slot(open, other, "CONFIRMED", -1);
        slot(open, other, "IN_PROGRESS", 5);
        slot(open, other, "IN_PROGRESS", -1);
        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED', closed_at = now() WHERE id = ?", closed);

        myList(MY_SURVEYS, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.pageInfo.size").value(20))
                .andExpect(jsonPath("$.data.content[0].surveyId").value(closed))
                .andExpect(jsonPath("$.data.content[0].closedAt").isString())
                .andExpect(jsonPath("$.data.content[0].canClose").value(false))
                .andExpect(jsonPath("$.data.content[0].canIncreaseTarget").value(true))
                .andExpect(jsonPath("$.data.content[1].surveyId").value(open))
                .andExpect(jsonPath("$.data.content[1].status").value("OPEN"))
                .andExpect(jsonPath("$.data.content[1].recruitment.confirmedCount").value(1))
                .andExpect(jsonPath("$.data.content[1].recruitment.inProgressCount").value(1))
                .andExpect(jsonPath("$.data.content[1].recruitment.remainingCount").value(0))
                .andExpect(jsonPath("$.data.content[1].canClose").value(true));

        String body = myList(MY_SURVEYS + "?size=1", owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].surveyId").value(closed))
                .andExpect(jsonPath("$.data.pageInfo.numberOfElements").value(1))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(true))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(body, "$.data.pageInfo.nextCursor");

        survey(owner, 2);
        myList(MY_SURVEYS + "?size=1&cursor=" + cursor, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].surveyId").value(open))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.pageInfo.nextCursor").value(nullValue()));
        myList(MY_RESPONSES + "?cursor=" + cursor, owner).andExpect(status().isBadRequest());
    }

    @Test
    void filtersOwnResponseHistoryAndMatchesSubmissionEligibility() throws Exception {
        UUID owner = member("ACTIVE", null);
        UUID viewer = member("ACTIVE", null);
        long acceptedSurvey = survey(owner, 2);
        long confirmed = slot(acceptedSurvey, viewer, "CONFIRMED", -1);
        jdbcTemplate.update("UPDATE survey_response SET submitted_at = now(), paid_minutes = 5 WHERE id = ?", confirmed);
        slot(acceptedSurvey, viewer, "IN_PROGRESS", -1);

        long closed = survey(owner, 3);
        long validBeforeClose = slot(closed, viewer, "IN_PROGRESS", 5);
        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED', closed_at = now() WHERE id = ?", closed);
        long expiredWithSpace = slot(survey(owner, 3), viewer, "IN_PROGRESS", -1);

        long full = survey(owner, 1);
        slot(full, owner, "IN_PROGRESS", 5);
        slot(full, viewer, "IN_PROGRESS", -1);
        long rejected = slot(full, viewer, "REJECTED", -1);
        jdbcTemplate.update("UPDATE survey_response SET submitted_at = now() WHERE id = ?", rejected);
        slot(full, viewer, "IN_PROGRESS", -1);
        slot(survey(owner, 1), owner, "IN_PROGRESS", 5);

        myList(MY_RESPONSES, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(4));
        myList(MY_RESPONSES + "?status=IN_PROGRESS", viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].responseId", containsInAnyOrder((int) validBeforeClose, (int) expiredWithSpace)))
                .andExpect(jsonPath("$.data.content[0].submittedAt").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.data.content[0].canCertify").value(true))
                .andExpect(jsonPath("$.data.content[1].canCertify").value(true));
        myList(MY_RESPONSES + "?status=ACCEPTED", viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].responseId").value(confirmed))
                .andExpect(jsonPath("$.data.content[0].paidMinutes").value(5))
                .andExpect(jsonPath("$.data.content[0].submittedAt").isString())
                .andExpect(jsonPath("$.data.content[0].canCertify").value(false));
        myList(MY_RESPONSES + "?status=NOT_ACCEPTED", viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].responseId").value(rejected))
                .andExpect(jsonPath("$.data.content[0].rejectionReason").value("SLOT_UNAVAILABLE"));
        detail(full, viewer).andExpect(jsonPath("$.data.certificationAction.enabled").value(false));

        String body = myList(MY_RESPONSES + "?size=1&status=IN_PROGRESS", viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].responseId").value(expiredWithSpace))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(true))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(body, "$.data.pageInfo.nextCursor");
        myList(MY_RESPONSES + "?size=1&status=IN_PROGRESS&cursor=" + cursor, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].responseId").value(validBeforeClose))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.pageInfo.nextCursor").value(nullValue()));
        myList(MY_RESPONSES + "?cursor=" + cursor, viewer).andExpect(status().isBadRequest());

        String newest = myList(MY_RESPONSES + "?size=2", viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].responseId").value(rejected))
                .andExpect(jsonPath("$.data.content[1].responseId").value(confirmed))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(true))
                .andReturn().getResponse().getContentAsString();
        String nextCursor = JsonPath.read(newest, "$.data.pageInfo.nextCursor");
        myList(MY_RESPONSES + "?size=2&cursor=" + nextCursor, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].responseId").value(expiredWithSpace))
                .andExpect(jsonPath("$.data.content[1].responseId").value(validBeforeClose))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false));

        jdbcTemplate.update("UPDATE survey_response SET expires_at = now() WHERE id = ?", validBeforeClose);
        myList(MY_RESPONSES + "?status=IN_PROGRESS", viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].responseId").value(expiredWithSpace));
    }

    @Test
    void continuesResponseHistoryAfterEmptyOrPartialPagesAtTheScanLimit() throws Exception {
        UUID owner = member("ACTIVE", null);
        UUID viewer = member("ACTIVE", null);
        long retriedSurvey = survey(owner, 2);
        long olderConfirmed = slot(retriedSurvey, viewer, "CONFIRMED", -1);
        jdbcTemplate.update("""
                UPDATE survey_response
                SET started_at = now() - interval '25 minutes', submitted_at = now() - interval '20 minutes'
                WHERE id = ?
                """, olderConfirmed);
        long active = slot(survey(owner, 2), viewer, "IN_PROGRESS", 5);
        long newestConfirmed = slot(survey(owner, 2), viewer, "CONFIRMED", -1);
        jdbcTemplate.update("UPDATE survey_response SET submitted_at = now() WHERE id = ?", newestConfirmed);
        jdbcTemplate.update("""
                INSERT INTO survey_response (survey_id, user_id, status, started_at, expires_at, created_at, updated_at)
                SELECT ?, ?, 'EXPIRED', now() - interval '10 minutes', now() - interval '1 minute', now(), now()
                FROM generate_series(1, 500)
                """, retriedSurvey, viewer);

        String inProgress = MY_RESPONSES + "?size=2&status=IN_PROGRESS";
        String empty = myList(inProgress, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(true))
                .andReturn().getResponse().getContentAsString();
        String emptyPageCursor = JsonPath.read(empty, "$.data.pageInfo.nextCursor");
        myList(inProgress + "&cursor=" + emptyPageCursor, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].responseId").value(active))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false));

        String all = MY_RESPONSES + "?size=2";
        String partial = myList(all, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].responseId").value(newestConfirmed))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(true))
                .andReturn().getResponse().getContentAsString();
        String partialPageCursor = JsonPath.read(partial, "$.data.pageInfo.nextCursor");
        myList(all + "&cursor=" + partialPageCursor, viewer).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.content[0].responseId").value(active))
                .andExpect(jsonPath("$.data.content[1].responseId").value(olderConfirmed))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.pageInfo.nextCursor").value(nullValue()));
    }

    @Test
    void requiresAuthenticationAndValidFilterForMyLists() throws Exception {
        mvc.perform(get(MY_SURVEYS)).andExpect(status().isUnauthorized());
        mvc.perform(get(MY_RESPONSES)).andExpect(status().isUnauthorized());
        UUID pending = member("PENDING", null);
        myList(MY_SURVEYS, pending).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("PROFILE_REQUIRED"));
        myList(MY_RESPONSES, pending).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("PROFILE_REQUIRED"));
        UUID active = member("ACTIVE", null);
        myList(MY_RESPONSES + "?status=INVALID", active).andExpect(status().isBadRequest());
        myList(MY_RESPONSES + "?size=51", active).andExpect(status().isBadRequest());
        myList(MY_SURVEYS + "?size=0", active).andExpect(status().isBadRequest());
        myList(MY_SURVEYS + "?cursor=invalid", active).andExpect(status().isBadRequest());
        myList(MY_RESPONSES, active).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty())
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false))
                .andExpect(jsonPath("$.data.pageInfo.nextCursor").value(nullValue()));
    }

    private String assertExplorePages(UUID viewer, String params, String sort, String direction, long... surveyIds)
            throws Exception {
        String firstCursor = null;
        String cursor = null;
        for (int page = 0; page < surveyIds.length; page++) {
            boolean hasNext = page + 1 < surveyIds.length;
            String url = EXPLORE + "?size=1&" + params + (cursor == null ? "" : "&cursor=" + cursor);
            ResultActions result = myList(url, viewer).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.content.length()").value(1))
                    .andExpect(jsonPath("$.data.content[0].surveyId").value(surveyIds[page]))
                    .andExpect(jsonPath("$.data.sort.sortCriteria").value(sort))
                    .andExpect(jsonPath("$.data.sort.sortOrder").value(direction))
                    .andExpect(jsonPath("$.data.pageInfo.hasNext").value(hasNext));
            if (hasNext) {
                result.andExpect(jsonPath("$.data.pageInfo.nextCursor").isString());
                cursor = JsonPath.read(result.andReturn().getResponse().getContentAsString(),
                        "$.data.pageInfo.nextCursor");
                if (page == 0) {
                    firstCursor = cursor;
                }
            } else {
                result.andExpect(jsonPath("$.data.pageInfo.nextCursor").value(nullValue()));
            }
        }
        return firstCursor;
    }

    private ResultActions myList(String path, UUID userId) throws Exception {
        entityManager.clear();
        String access = jwtProvider.issueAccessToken(userId).value();
        return mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + access));
    }

    private ResultActions detail(long surveyId, UUID userId) throws Exception {
        entityManager.clear();
        String access = jwtProvider.issueAccessToken(userId).value();
        return mvc.perform(get(DETAIL, surveyId).header(HttpHeaders.AUTHORIZATION, "Bearer " + access));
    }

    private UUID member(String status, String region) {
        UUID userId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO users (user_id, kakao_id, birth_date, role, status, created_at, updated_at)
                VALUES (?, ?, DATE '2000-01-01', 'USER', ?, now(), now())
                """, userId, userId.toString(), status);
        if (status.equals("ACTIVE")) {
            jdbcTemplate.update("""
                    INSERT INTO user_profile (user_id, gender, job, region, created_at, updated_at)
                    VALUES (?, 'FEMALE', 'EMPLOYEE', ?, now(), now())
                    """, userId, region);
        }
        return userId;
    }

    private long survey(UUID owner, int targetCount) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO survey (user_id, title, external_url, status, target_count, duration_minutes, pay_minutes,
                    target_description, created_at, updated_at)
                VALUES (?, '업무 도구 조사', 'https://example.com/form', 'OPEN', ?, 5, 5, '업무 도구를 사용해 본 분',
                    now(), now()) RETURNING id
                """, Long.class, owner, targetCount);
    }

    private void condition(long surveyId, String item, String value) {
        jdbcTemplate.update("""
                INSERT INTO survey_target_condition (survey_id, item, value, created_at, updated_at)
                VALUES (?, ?, ?, now(), now())
                """, surveyId, item, value);
    }

    private long seedSurvey(String type, int targetCount) {
        UUID admin = member("ACTIVE", null);
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id = ?", admin);
        return jdbcTemplate.queryForObject("""
                INSERT INTO survey (user_id, registered_by, survey_type, title, external_url, status, target_count,
                    duration_minutes, pay_minutes, target_description, created_at, updated_at)
                SELECT user_id, ?, ?, '시드 설문', 'https://example.com/form', 'OPEN', ?, 5, 5, '참여자', now(), now()
                FROM users WHERE is_bonus_issuer RETURNING id
                """, Long.class, admin, type, targetCount);
    }

    private long slot(long surveyId, UUID userId, String status, int expiresInMinutes) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO survey_response (survey_id, user_id, status, started_at, expires_at, created_at, updated_at)
                VALUES (?, ?, ?, now() - interval '10 minutes', now() + make_interval(mins => ?), now(), now())
                RETURNING id
                """, Long.class, surveyId, userId, status, expiresInMinutes);
    }
}
