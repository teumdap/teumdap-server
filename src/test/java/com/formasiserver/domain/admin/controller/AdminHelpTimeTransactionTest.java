package com.formasiserver.domain.admin.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.helptime.entity.TimeAccount;
import com.formasiserver.domain.helptime.entity.TimeTransaction;
import com.formasiserver.domain.helptime.entity.TimeTransfer;
import com.formasiserver.domain.helptime.repository.TimeAccountRepository;
import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyResponse;
import com.formasiserver.domain.survey.entity.SurveyType;
import com.formasiserver.domain.user.entity.User;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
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
class AdminHelpTimeTransactionTest {

    private static final String TRANSACTIONS_URL = "/api/v1/admin/help-time/transactions";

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
    void listsSystemMovementsWithStableOrderingAndSearch() throws Exception {
        var issuer = timeAccountRepository.findForUpdateByOwnerType("BONUS_ISSUER").orElseThrow();
        issuer.getUser().changeNickname("시간운영");
        User owner = persistUser("일반등록자");
        User respondent = persistUser("혜택응답자");
        var ownerAccount = persist(TimeAccount.forUser(owner));
        var respondentAccount = persist(TimeAccount.forUser(respondent));
        Survey seed = persist(Survey.builder().user(issuer.getUser()).registeredBy(owner.getUserId())
                .surveyType(SurveyType.SIGNUP_BENEFIT).title("Seed_혜택 설문").externalUrl("https://example.com/form")
                .durationMinutes(15).targetCount(8).build());
        Survey general = persist(Survey.builder().user(owner).title("일반 설문").externalUrl("https://example.com/form")
                .durationMinutes(10).targetCount(5).build());
        var seedReserve = persist(TimeAccount.forSurvey(seed));
        var generalReserve = persist(TimeAccount.forSurvey(general));
        var response = persist(SurveyResponse.start(seed, respondent, Instant.now()));

        var registration = persist(TimeTransfer.forSurveyRegistration(seed.getId()));
        persist(TimeTransaction.of(issuer, registration, -120, 0));
        persist(TimeTransaction.of(seedReserve, registration, 120, 0));
        var grant = persist(TimeTransfer.forSignupBonusGrant(seed.getId(), response.getId()));
        persist(TimeTransaction.of(seedReserve, grant, -15, 0));
        persist(TimeTransaction.of(respondentAccount, grant, 0, 15));
        var refund = persist(TimeTransfer.forSurveyCloseRefund(general.getId(), null));
        persist(TimeTransaction.of(generalReserve, refund, -10, -5));
        persist(TimeTransaction.of(ownerAccount, refund, 10, 0));
        persist(TimeTransaction.of(issuer, refund, 5, 0));
        var seedClose = persist(TimeTransfer.forSurveyCloseRefund(seed.getId(), null));
        persist(TimeTransaction.of(seedReserve, seedClose, -105, 0));
        persist(TimeTransaction.of(issuer, seedClose, 105, 0));
        var expiry = persist(TimeTransfer.forSignupBonusExpiry());
        persist(TimeTransaction.of(respondentAccount, expiry, 0, -15));
        persist(TimeTransaction.of(issuer, expiry, 15, 0));
        var reclaim = persist(TimeTransfer.forReportReclaim(seed.getId(), response.getId()));
        persist(TimeTransaction.of(respondentAccount, reclaim, -15, 0));
        persist(TimeTransaction.of(issuer, reclaim, 15, 0));
        var regularRegistration = persist(TimeTransfer.forSurveyRegistration(general.getId()));
        persist(TimeTransaction.of(ownerAccount, regularRegistration, -50, 0));
        persist(TimeTransaction.of(generalReserve, regularRegistration, 50, 0));
        entityManager.flush();
        String alignCreatedAt = "UPDATE time_transaction SET created_at = TIMESTAMPTZ '2026-12-20 00:00:00+00'";
        jdbcTemplate.update(alignCreatedAt);

        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN")).param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.content[0].type").value("SURVEY_RESPONSE_RECLAIMED"))
                .andExpect(jsonPath("$.data.content[0].typeName").value("시드 설문 응답 보상 회수"))
                .andExpect(jsonPath("$.data.content[1].typeName").value("혜택 기간 만료로 사라짐"));

        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN"))
                        .param("page", "1").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.content[0].typeName").value("시드 설문 마감으로 돌려받음"))
                .andExpect(jsonPath("$.data.content[1].type").value("SURVEY_CLOSE_REFUND"))
                .andExpect(jsonPath("$.data.content[1].typeName").value("일반 설문의 만료된 혜택을 돌려받음"))
                .andExpect(jsonPath("$.data.content[1].surveyType").value("GENERAL"))
                .andExpect(jsonPath("$.data.content[1].from").value("보관: 일반 설문"))
                .andExpect(jsonPath("$.data.content[1].to").value("시간운영(시스템)"))
                .andExpect(jsonPath("$.data.content[1].minutes").value(5));

        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN"))
                        .param("all", "true").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.content.length()").value(6))
                .andExpect(jsonPath("$.data.content[4].createdAt").value("2026-12-20T09:00:00+09:00"))
                .andExpect(jsonPath("$.data.content[4].typeName").value("신규 가입 혜택 지급"))
                .andExpect(jsonPath("$.data.content[4].from").value("시간운영(시스템)"))
                .andExpect(jsonPath("$.data.content[4].to").value("혜택응답자"))
                .andExpect(jsonPath("$.data.content[4].minutes").value(15))
                .andExpect(jsonPath("$.data.content[5].typeName").value("설문 등록으로 사용(시드 설문)"));

        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN")).param("keyword", " seed_ "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.content[0].from").value("보관: Seed_혜택 설문"))
                .andExpect(jsonPath("$.data.content[1].to").value("보관: Seed_혜택 설문"));
        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN")).param("keyword", "혜택응답자"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(3));
        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN")).param("keyword", "일반등록자"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty());

        var generalResponse = persist(SurveyResponse.start(general, respondent, Instant.now()));
        var seedSlotRefund = persist(TimeTransfer.forSurveyCloseRefund(seed.getId(), response.getId()));
        persist(TimeTransaction.of(seedReserve, seedSlotRefund, -15, 0));
        persist(TimeTransaction.of(issuer, seedSlotRefund, 15, 0));
        var generalSlotRefund = persist(TimeTransfer.forSurveyCloseRefund(general.getId(), generalResponse.getId()));
        persist(TimeTransaction.of(generalReserve, generalSlotRefund, 0, -10));
        persist(TimeTransaction.of(issuer, generalSlotRefund, 10, 0));
        entityManager.flush();
        jdbcTemplate.update(alignCreatedAt);

        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN")).param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].type").value("SURVEY_SLOT_EXPIRED_REFUND"))
                .andExpect(jsonPath("$.data.content[0].typeName").value("일반 설문의 만료된 혜택을 돌려받음"))
                .andExpect(jsonPath("$.data.content[1].type").value("SURVEY_SLOT_EXPIRED_REFUND"))
                .andExpect(jsonPath("$.data.content[1].typeName").value("시드 설문 슬롯 만료로 돌려받음"));

        assertThat(jdbcTemplate.queryForList("""
                SELECT account.owner_type
                FROM time_transaction entry
                JOIN time_transfer transfer ON transfer.id = entry.time_transfer_id
                JOIN time_account account ON account.id = entry.time_account_id
                WHERE transfer.type = 'SIGNUP_BONUS_GRANTED'
                ORDER BY entry.id
                """, String.class)).isEqualTo(List.of("SURVEY", "USER"));

        respondent.withdraw();
        entityManager.flush();
        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[?(@.from == '탈퇴한 사용자')]", hasSize(2)))
                .andExpect(jsonPath("$.data.content[?(@.to == '탈퇴한 사용자')]", hasSize(1)));
        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN")).param("keyword", "혜택응답자"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty());
    }

    @Test
    void enforcesAdminAccessAndPaginationBounds() throws Exception {
        mvc.perform(get(TRANSACTIONS_URL)).andExpect(status().isUnauthorized());
        mvc.perform(get(TRANSACTIONS_URL).with(user("member").roles("USER"))).andExpect(status().isForbidden());
        mvc.perform(get(TRANSACTIONS_URL).with(user("admin").roles("ADMIN")).param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    private User persistUser(String nickname) {
        User user = User.of(UUID.randomUUID().toString());
        user.changeNickname(nickname);
        return persist(user);
    }

    private <T> T persist(T entity) {
        entityManager.persist(entity);
        return entity;
    }
}
