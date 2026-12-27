package com.formasiserver.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.auth.jwt.JwtProvider;
import com.formasiserver.domain.auth.repository.AuthTokenRedisRepository;
import com.formasiserver.domain.user.entity.UserStatus;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
class SignupBenefitModalDismissalTest {

    private static final String ME = "/api/v1/users/me";
    private static final String DISMISSAL = ME + "/signup-benefit-modal/dismissal";
    private static final String DISMISSED_AT = "$.data.signupBenefitModalDismissedAt";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JwtProvider jwtProvider;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @MockitoBean
    private AuthTokenRedisRepository tokenRepository;

    @Test
    void keepsTheFirstDismissalAcrossSessionsAndOnlyForTheSignedInAccount() throws Exception {
        UUID userId = member(UserStatus.ACTIVE);
        UUID otherId = member(UserStatus.ACTIVE);
        try {
            mvc.perform(me(access(userId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(DISMISSED_AT).value(nullValue()));

            Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);
            String dismissedAt = dismiss(dismissal(access(userId)).param("userId", otherId.toString()));
            assertThat(Instant.parse(dismissedAt)).isBetween(before, Instant.now());

            String anotherSession = access(userId);
            mvc.perform(me(anotherSession))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(DISMISSED_AT).value(dismissedAt));
            assertThat(dismiss(dismissal(anotherSession))).isEqualTo(dismissedAt);

            mvc.perform(me(access(otherId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(DISMISSED_AT).value(nullValue()));
        } finally {
            jdbcTemplate.update("DELETE FROM users WHERE user_id IN (?, ?)", userId, otherId);
        }
    }

    @Test
    void returnsTheSameTimestampForConcurrentDismissals() throws Exception {
        UUID userId = member(UserStatus.ACTIVE);
        try (var executor = Executors.newFixedThreadPool(2)) {
            String firstSession = access(userId);
            String secondSession = access(userId);
            var start = new CyclicBarrier(2);
            var first = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return dismiss(dismissal(firstSession));
            });
            var second = executor.submit(() -> {
                start.await(5, TimeUnit.SECONDS);
                return dismiss(dismissal(secondSession));
            });

            String dismissedAt = first.get(10, TimeUnit.SECONDS);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(dismissedAt);
            mvc.perform(me(access(userId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(DISMISSED_AT).value(dismissedAt));
        } finally {
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", userId);
        }
    }

    @Test
    void requiresAnAuthenticatedActiveMember() throws Exception {
        mvc.perform(put(DISMISSAL)).andExpect(status().isUnauthorized());

        UUID pending = member(UserStatus.PENDING);
        try {
            mvc.perform(dismissal(access(pending)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("PROFILE_REQUIRED"));
            mvc.perform(me(access(pending)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath(DISMISSED_AT).value(nullValue()));
        } finally {
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", pending);
        }
    }

    private UUID member(UserStatus status) {
        UUID userId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO users (user_id, kakao_id, birth_date, role, status, created_at, updated_at)
                VALUES (?, ?, DATE '2000-01-01', 'USER', ?, now(), now())
                """, userId, userId.toString(), status.name());
        return userId;
    }

    private String access(UUID userId) {
        return "Bearer " + jwtProvider.issueAccessToken(userId).value();
    }

    private MockHttpServletRequestBuilder me(String access) {
        return get(ME).header(HttpHeaders.AUTHORIZATION, access);
    }

    private MockHttpServletRequestBuilder dismissal(String access) {
        return put(DISMISSAL).header(HttpHeaders.AUTHORIZATION, access);
    }

    private String dismiss(MockHttpServletRequestBuilder request) throws Exception {
        String body = mvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath(DISMISSED_AT).isString())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, DISMISSED_AT);
    }
}
