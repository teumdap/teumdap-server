package com.formasiserver.domain.admin.controller;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AdminUserProgressTest {

    private static final String URL = "/api/v1/admin/user-progress";
    private static final Instant SIGNUP = Instant.parse("2026-12-01T00:00:00Z");

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void requiresAnAdmin() throws Exception {
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(URL).with(user("member").roles("USER"))).andExpect(status().isForbidden());
    }

    @Test
    void returnsMissingMilestonesAndKeepsPagesConsistentWithFilteredAllResults() throws Exception {
        UUID first = insertUser("ProgressA", "SUSPENDED", SIGNUP.plusSeconds(1));
        UUID second = insertUser("ProgressB", "ACTIVE", SIGNUP);
        UUID unnamed = insertUser(null, "PENDING", SIGNUP.plusSeconds(2));
        jdbc.update("""
                insert into user_profile (user_id, gender, job, created_at, updated_at)
                values (?, 'MALE', 'STUDENT', ?, ?)
                """, second, Timestamp.from(SIGNUP), Timestamp.from(SIGNUP));

        mvc.perform(get(URL).with(user("admin").roles("ADMIN")).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].userId").value(unnamed.toString()))
                .andExpect(jsonPath("$.data.content[0].nickname").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].profileCreatedAt").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].lastActivityAt").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].bonusRemainingDays").value(nullValue()))
                .andExpect(jsonPath("$.data.content[0].balanceMinutes").value(0));

        mvc.perform(get(URL).with(user("admin").roles("ADMIN")).param("keyword", " progress ")
                        .param("blockedOnly", "true").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].userId", contains(first.toString())))
                .andExpect(jsonPath("$.data.content[0].status").value("SUSPENDED"))
                .andExpect(jsonPath("$.data.content[0].blockedStage").value("PROFILE"))
                .andExpect(jsonPath("$.data.hasNext").value(true));

        mvc.perform(get(URL).with(user("admin").roles("ADMIN")).param("keyword", "Progress")
                        .param("blockedOnly", "true").param("size", "1").param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].userId", contains(second.toString())))
                .andExpect(jsonPath("$.data.content[0].profileCreatedAt").value(SIGNUP.toString()))
                .andExpect(jsonPath("$.data.content[0].blockedStage").value("BONUS_SURVEY"))
                .andExpect(jsonPath("$.data.content[0].gender").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.content[0].job").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.hasNext").value(false));

        mvc.perform(get(URL).with(user("admin").roles("ADMIN")).param("keyword", "Progress")
                        .param("blockedOnly", "true").param("size", "1").param("page", "9").param("all", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].userId", contains(first.toString(), second.toString())))
                .andExpect(jsonPath("$.data.hasNext").value(false));

        mvc.perform(get(URL).with(user("admin").roles("ADMIN")).param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    private UUID insertUser(String nickname, String userStatus, Instant signedUpAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into users (user_id, nickname, role, status, birth_date, created_at, updated_at)
                values (?, ?, 'USER', ?, date '2000-01-01', ?, ?)
                """, id, nickname, userStatus, Timestamp.from(signedUpAt), Timestamp.from(signedUpAt));
        return id;
    }
}
