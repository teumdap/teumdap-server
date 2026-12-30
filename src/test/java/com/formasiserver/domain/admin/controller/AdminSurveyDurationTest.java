package com.formasiserver.domain.admin.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.auth.security.AuthenticatedUser;
import com.formasiserver.domain.helptime.repository.TimeAccountRepository;
import com.formasiserver.domain.survey.entity.PerceivedDuration;
import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyResponse;
import com.formasiserver.domain.survey.entity.SurveyType;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.entity.UserRole;
import com.formasiserver.domain.user.entity.UserStatus;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
class AdminSurveyDurationTest {

    private static final String URL = "/api/v1/admin/survey-durations";
    private static final Instant STARTED_AT = Instant.parse("2026-12-21T00:00:00Z");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private TimeAccountRepository timeAccountRepository;

    @Test
    @Transactional
    void includesBothSeedTypesAndAggregatesOnlyConfirmedResponses() throws Exception {
        User issuer = timeAccountRepository.findForUpdateByOwnerType("BONUS_ISSUER").orElseThrow().getUser();
        issuer.changeNickname("시스템등록자");
        User owner = persistUser();
        owner.changeNickname("SeedAdmin");
        Survey exact = persistSurvey("Duration_정확히 30%", SurveyType.SIGNUP_BENEFIT, issuer, owner);
        Survey empty = persistSurvey("Duration_체감 응답 없음", SurveyType.CIRCULATION_SEED, issuer, owner);
        Survey below = persistSurvey("Duration_30% 미만", SurveyType.GENERAL, owner, null);
        Survey above = persistSurvey("Duration_30% 이상", SurveyType.GENERAL, owner, null);
        persistSurvey("DurationX검색 제외", SurveyType.GENERAL, owner, null);

        SurveyResponse olderResponse = finish(exact, PerceivedDuration.MUCH_LONGER, 120, true);
        finish(exact, PerceivedDuration.SLIGHTLY_LONGER, 270, true);
        finish(exact, PerceivedDuration.SLIGHTLY_LONGER, 270, true);
        finish(exact, PerceivedDuration.SLIGHTLY_SHORTER, 270, true);
        finish(exact, PerceivedDuration.MUCH_SHORTER, 270, true);
        finish(exact, PerceivedDuration.UNSURE, 270, true);
        for (int i = 0; i < 4; i++) {
            finish(exact, PerceivedDuration.ABOUT_THE_SAME, 270, true);
        }
        finish(exact, null, 270, true);
        finish(exact, PerceivedDuration.MUCH_LONGER, 900, false);
        persist(SurveyResponse.start(exact, persistUser(), STARTED_AT));
        finish(empty, PerceivedDuration.MUCH_LONGER, 120, false);
        finish(below, PerceivedDuration.MUCH_LONGER, 120, true);
        for (int i = 0; i < 3; i++) {
            finish(below, PerceivedDuration.ABOUT_THE_SAME, 120, true);
        }
        finish(above, PerceivedDuration.MUCH_LONGER, 120, true);
        entityManager.flush();
        jdbcTemplate.update("update survey_response set actual_duration_seconds = null, submitted_at = ? where id = ?",
                Timestamp.from(STARTED_AT.plusSeconds(121).plusMillis(750)), olderResponse.getId());
        jdbcTemplate.update("update survey set created_at = ? where id in (?, ?, ?, ?)",
                Timestamp.from(STARTED_AT), exact.getId(), empty.getId(), below.getId(), above.getId());

        RequestPostProcessor admin = admin(UUID.randomUUID());
        mvc.perform(get(URL).with(admin).param("keyword", " duration_ ").param("all", "true").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.content.length()").value(4))
                .andExpect(jsonPath("$.data.content[1].longPercentage").value(25))
                .andExpect(jsonPath("$.data.content[1].longThresholdMet").value(false))
                .andExpect(jsonPath("$.data.content[1].registrantNickname").value("SeedAdmin"))
                .andExpect(jsonPath("$.data.content[2].surveyType").value("CIRCULATION_SEED"))
                .andExpect(jsonPath("$.data.content[2].registrantNickname").value("시스템등록자"))
                .andExpect(jsonPath("$.data.content[2].averageActualMinutes").value(nullValue()))
                .andExpect(jsonPath("$.data.content[2].longPercentage").value(nullValue()))
                .andExpect(jsonPath("$.data.content[2].longThresholdMet").value(false))
                .andExpect(jsonPath("$.data.content[2].distribution[0].count").value(0))
                .andExpect(jsonPath("$.data.content[2].distribution[0].percentage").value(nullValue()))
                .andExpect(jsonPath("$.data.content[3].surveyType").value("SIGNUP_BENEFIT"))
                .andExpect(jsonPath("$.data.content[3].registrantNickname").value("시스템등록자"))
                .andExpect(jsonPath("$.data.content[3].durationMinutes").value(10))
                .andExpect(jsonPath("$.data.content[3].averageActualMinutes").value(4.28))
                .andExpect(jsonPath("$.data.content[3].perceivedResponseCount").value(10))
                .andExpect(jsonPath("$.data.content[3].longPercentage").value(30))
                .andExpect(jsonPath("$.data.content[3].longThresholdMet").value(true))
                .andExpect(jsonPath("$.data.content[3].distribution[*].count", contains(1, 2, 4, 1, 1, 1)))
                .andExpect(jsonPath("$.data.content[3].distribution[5].perceivedDuration").value("UNSURE"))
                .andExpect(jsonPath("$.data.content[3].distribution[5].percentage").value(10));

        mvc.perform(get(URL).with(admin).param("keyword", "Duration_").param("longOnly", "true").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.content[0].title").value(above.getTitle()));
        mvc.perform(get(URL).with(admin).param("keyword", "Duration_").param("longOnly", "true")
                        .param("size", "1").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.content[0].title").value(exact.getTitle()));
        mvc.perform(get(URL).with(admin).param("keyword", "Duration_").param("longOnly", "true").param("all", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.content.length()").value(2));

        mvc.perform(get(URL).with(admin).param("keyword", " seedadmin ").param("longOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].title").value(above.getTitle()));
    }

    @Test
    @Transactional
    void substitutesDisplayNameForWithdrawnRegistrantAndSearchesByIt() throws Exception {
        User owner = persistUser();
        owner.changeNickname("OldOwner");
        Survey survey = persistSurvey("등록자 탈퇴 설문", SurveyType.GENERAL, owner, null);
        owner.withdraw();
        entityManager.flush();

        RequestPostProcessor admin = admin(UUID.randomUUID());
        mvc.perform(get(URL).with(admin).param("keyword", "탈퇴한 사용자"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].title").value(survey.getTitle()))
                .andExpect(jsonPath("$.data.content[0].registrantNickname").value("탈퇴한 사용자"));
        mvc.perform(get(URL).with(admin).param("keyword", "OldOwner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty());
    }

    @Test
    void enforcesAdminAccessAndPaginationBounds() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(user("member").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(get(URL).with(admin(UUID.randomUUID())).param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @Transactional
    void savesEachAdminsMeasurementAndKeepsPastMeasurementsInReviewAndAverage() throws Exception {
        User owner = persistUser();
        Survey survey = persistSurvey("운영진 측정 설문", SurveyType.GENERAL, owner, null);
        User first = persistAdmin("운영진A");
        User second = persistAdmin("운영진B");
        String measurementUrl = URL + "/" + survey.getId() + "/measurement";

        mvc.perform(get(URL).with(admin(first.getUserId())).param("keyword", survey.getTitle()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.adminColumns[?(@.editable == true)].nickname", contains("운영진A")))
                .andExpect(jsonPath("$.data.content[0].adminMeasurements").isEmpty())
                .andExpect(jsonPath("$.data.content[0].averageAdminMeasuredMinutes").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].reviewed").value(false));

        saveMeasurement(measurementUrl, first, 4);
        MeasurementTimes initial = measurementTimes(survey, first);
        assertThat(initial.updatedAt()).isEqualTo(initial.createdAt());
        mvc.perform(get(URL).with(admin(second.getUserId())).param("keyword", survey.getTitle()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].reviewed").value(true));

        saveMeasurement(measurementUrl, second, 7);
        saveMeasurement(measurementUrl, first, 8);
        saveMeasurement(measurementUrl, first, 8);
        MeasurementTimes updated = measurementTimes(survey, first);
        assertThat(updated.createdAt()).isEqualTo(initial.createdAt());
        assertThat(updated.updatedAt()).isAfter(initial.updatedAt());
        assertThat(jdbcTemplate.queryForObject("""
                select count(*) from admin_survey_duration_measurement where survey_id = ?
                """, Integer.class, survey.getId())).isEqualTo(2);

        mvc.perform(get(URL).with(admin(first.getUserId())).param("keyword", survey.getTitle()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].adminMeasurements[*].measuredMinutes", containsInAnyOrder(8, 7)))
                .andExpect(jsonPath("$.data.content[0].averageAdminMeasuredMinutes").value(7.5));

        User observer = persistAdmin("운영진C");
        jdbcTemplate.update("update users set role = 'USER' where user_id = ?", first.getUserId());
        second.withdraw();
        entityManager.flush();
        mvc.perform(get(URL).with(admin(observer.getUserId())).param("keyword", survey.getTitle()).param("all", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.adminColumns[*].nickname", contains("운영진C")))
                .andExpect(jsonPath("$.data.content[0].adminMeasurements").isEmpty())
                .andExpect(jsonPath("$.data.content[0].averageAdminMeasuredMinutes").value(7.5))
                .andExpect(jsonPath("$.data.content[0].reviewed").value(true));
    }

    @Test
    @Transactional
    void rejectsInvalidMeasurementsAndRequiresAnAdminAndAnExistingSurvey() throws Exception {
        User admin = persistAdmin("운영진");
        String missingUrl = URL + "/" + Long.MAX_VALUE + "/measurement";
        String validInput = "{\"measuredMinutes\":5}";
        mvc.perform(put(missingUrl).contentType(MediaType.APPLICATION_JSON).content(validInput))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(missingUrl).with(user("member").roles("USER")).contentType(MediaType.APPLICATION_JSON).content(validInput))
                .andExpect(status().isForbidden());
        mvc.perform(put(missingUrl).with(admin(admin.getUserId(), UserStatus.PENDING))
                        .contentType(MediaType.APPLICATION_JSON).content(validInput))
                .andExpect(status().isForbidden());
        mvc.perform(put(missingUrl).with(admin(admin.getUserId())).contentType(MediaType.APPLICATION_JSON).content(validInput))
                .andExpect(status().isNotFound());

        for (String input : List.of("{}", "{\"measuredMinutes\":null}", "{\"measuredMinutes\":0}",
                "{\"measuredMinutes\":-1}", "{\"measuredMinutes\":3.2}", "{\"measuredMinutes\":2147483648}")) {
            mvc.perform(put(missingUrl).with(admin(admin.getUserId())).contentType(MediaType.APPLICATION_JSON).content(input))
                    .andExpect(status().isBadRequest());
        }
    }

    private void saveMeasurement(String url, User admin, int minutes) throws Exception {
        mvc.perform(put(url).with(admin(admin.getUserId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"measuredMinutes\":%d}".formatted(minutes)))
                .andExpect(status().isNoContent());
    }

    private MeasurementTimes measurementTimes(Survey survey, User admin) {
        return jdbcTemplate.queryForObject("""
                select created_at, updated_at from admin_survey_duration_measurement
                where survey_id = ? and admin_user_id = ?
                """, (rs, rowNum) -> new MeasurementTimes(rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()), survey.getId(), admin.getUserId());
    }

    private record MeasurementTimes(Instant createdAt, Instant updatedAt) {
    }

    private static RequestPostProcessor admin(UUID userId) {
        return admin(userId, UserStatus.ACTIVE);
    }

    private static RequestPostProcessor admin(UUID userId, UserStatus status) {
        AuthenticatedUser principal = new AuthenticatedUser(userId, UserRole.ADMIN, status);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    private User persistAdmin(String nickname) {
        User user = persistUser();
        user.changeNickname(nickname);
        entityManager.flush();
        jdbcTemplate.update("""
                update users set role = 'ADMIN', status = 'ACTIVE', birth_date = date '2000-01-01' where user_id = ?
                """, user.getUserId());
        entityManager.refresh(user);
        return user;
    }

    private User persistUser() {
        return persist(User.of(UUID.randomUUID().toString()));
    }

    private Survey persistSurvey(String title, SurveyType type, User owner, User admin) {
        return persist(Survey.builder().user(owner).registeredBy(admin == null ? null : admin.getUserId())
                .surveyType(type).title(title).externalUrl("https://example.com/form")
                .durationMinutes(10).targetCount(20).build());
    }

    private SurveyResponse finish(Survey survey, PerceivedDuration duration, long seconds, boolean confirmed) {
        SurveyResponse response = SurveyResponse.start(survey, persistUser(), STARTED_AT);
        response.finish(STARTED_AT.plusSeconds(seconds), "test/screenshot.png", duration, confirmed);
        return persist(response);
    }

    private <T> T persist(T entity) {
        entityManager.persist(entity);
        return entity;
    }
}
