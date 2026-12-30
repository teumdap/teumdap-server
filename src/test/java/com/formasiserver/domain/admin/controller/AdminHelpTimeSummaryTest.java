package com.formasiserver.domain.admin.controller;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.user.entity.User;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
class AdminHelpTimeSummaryTest {

    private static final String SUMMARY_URL = "/api/v1/admin/help-time/summary";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @Transactional
    void totalsEveryAccountAndReportsTheActualAmountWhenUnbalanced() throws Exception {
        User owner = User.of(UUID.randomUUID().toString());
        entityManager.persist(owner);
        Survey survey = Survey.builder().user(owner).title("도움 시간 합계 테스트")
                .externalUrl("https://example.com/form").durationMinutes(10).targetCount(5).build();
        entityManager.persist(survey);
        entityManager.flush();

        jdbcTemplate.update("""
                INSERT INTO time_account (owner_type, user_id, balance, bonus_balance, created_at, updated_at)
                VALUES ('USER', ?, ?, 5, now(), now())
                """, owner.getUserId(), Integer.MAX_VALUE);
        jdbcTemplate.update("""
                INSERT INTO time_account (owner_type, survey_id, balance, bonus_balance, created_at, updated_at)
                VALUES ('SURVEY', ?, 10, 15, now(), now())
                """, survey.getId());
        long systemBalanceMinutes = -(Integer.MAX_VALUE + 30L);
        jdbcTemplate.update("UPDATE time_account SET balance = ? WHERE owner_type = 'BONUS_ISSUER'",
                systemBalanceMinutes);

        mvc.perform(get(SUMMARY_URL).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.totalMinutes").value(0))
                .andExpect(jsonPath("$.data.systemBalanceMinutes").value(systemBalanceMinutes))
                .andExpect(jsonPath("$.data.balanced").value(true));

        jdbcTemplate.update("UPDATE time_account SET bonus_balance = 22 WHERE survey_id = ?", survey.getId());

        mvc.perform(get(SUMMARY_URL).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalMinutes").value(7))
                .andExpect(jsonPath("$.data.systemBalanceMinutes").value(systemBalanceMinutes))
                .andExpect(jsonPath("$.data.balanced").value(false));
    }

    @Test
    void requiresAdminAccess() throws Exception {
        mvc.perform(get(SUMMARY_URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(SUMMARY_URL).with(user("member").roles("USER"))).andExpect(status().isForbidden());
    }
}
