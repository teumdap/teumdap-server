package com.formasiserver.domain.survey.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.admin.dto.request.AdminReportCancelRequest;
import com.formasiserver.domain.admin.dto.request.AdminReportDecisionRequest;
import com.formasiserver.domain.admin.service.AdminService;
import com.formasiserver.domain.auth.jwt.JwtProvider;
import com.formasiserver.domain.auth.repository.AuthTokenRedisRepository;
import com.formasiserver.domain.notification.service.NotificationCleanupScheduler;
import com.formasiserver.domain.survey.dto.request.SurveySubmitRequest;
import com.formasiserver.domain.survey.dto.response.SurveyScreenshotUploadResponse;
import com.formasiserver.domain.survey.entity.PerceivedDuration;
import com.formasiserver.domain.survey.entity.SurveyResponseStatus;
import com.formasiserver.domain.survey.entity.SurveyStatus;
import com.formasiserver.domain.survey.infra.SurveyScreenshotStorage;
import com.formasiserver.domain.survey.infra.SurveyScreenshotStorage.SignedRead;
import com.formasiserver.domain.survey.service.SurveyCloseRefundScheduler;
import com.formasiserver.domain.survey.service.SurveyService;
import com.formasiserver.domain.user.service.AccountWithdrawalService;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = "survey.close-refund.interval=1d")
@AutoConfigureMockMvc
class SurveyStartTest {

    private static final String START = "/api/v1/surveys/{surveyId}/responses/start";
    private static final String UPLOAD = "/api/v1/surveys/{surveyId}/responses/{responseId}/uploads";
    private static final String SUBMIT = "/api/v1/surveys/{surveyId}/responses/{responseId}/submit";
    private static final String RECEIVED = "/api/v1/surveys/{surveyId}/responses";
    private static final String SCREENSHOT = RECEIVED + "/{responseId}/screenshot";
    private static final String REPORT = RECEIVED + "/{responseId}/report";
    private static final String REPORT_UPLOAD = REPORT + "/uploads";
    private static final String RESPONDENT_REPORT = "/api/v1/surveys/reports/{reportId}/reclaim-detail";
    private static final String ADMIN_REPORTS = "/api/v1/admin/reports";
    private static final String CANCEL_REPORT = ADMIN_REPORTS + "/{id}/cancel";
    private static final String CANCEL_FROM_OPERATOR = """
            {"fundingSource":"OPERATOR_ACCOUNT"}
            """;
    private static final String CANCEL_FROM_REPORTER = """
            {"fundingSource":"REPORTER_ACCOUNT"}
            """;
    private static final String CLOSE = "/api/v1/surveys/{surveyId}/close";
    private static final String TARGET_INCREASES = "/api/v1/surveys/{surveyId}/target-increases";
    private static final String OBJECT_KEY = "screenshot-key";
    private static final String NOTIFICATIONS = "/api/v1/notifications";
    private static final String REPORT_BODY = """
            {"reason":"OTHER","reasonOther":"직접 입력한 사유","details":"상세 설명","evidenceKeys":["evidence-1","evidence-2"]}
            """;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JwtProvider jwtProvider;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private SurveyCloseRefundScheduler closeRefundScheduler;
    @Autowired
    private NotificationCleanupScheduler notificationCleanupScheduler;
    @Autowired
    private SurveyService surveyService;
    @Autowired
    private AccountWithdrawalService withdrawalService;
    @Autowired
    private AdminService adminService;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @MockitoBean
    private AuthTokenRedisRepository tokenRepository;
    @MockitoBean
    private SurveyScreenshotStorage screenshotStorage;

    private final List<UUID> users = new ArrayList<>();
    private final List<Long> surveys = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (long surveyId : surveys) {
            jdbcTemplate.update("""
                    UPDATE time_account SET balance = balance - refund.amount
                    FROM (
                        SELECT t.time_account_id, SUM(t.amount) AS amount
                        FROM time_transaction t JOIN time_transfer f ON f.id = t.time_transfer_id
                        WHERE f.survey_id = ?
                        GROUP BY t.time_account_id
                    ) refund
                    WHERE time_account.id = refund.time_account_id AND owner_type = 'BONUS_ISSUER'
                    """, surveyId);
            jdbcTemplate.update("""
                    DELETE FROM time_transaction WHERE time_transfer_id IN
                        (SELECT id FROM time_transfer WHERE survey_id = ?)
                    """, surveyId);
            jdbcTemplate.update("DELETE FROM time_transfer WHERE survey_id = ?", surveyId);
            jdbcTemplate.update("DELETE FROM time_account WHERE survey_id = ?", surveyId);
            jdbcTemplate.update("""
                    DELETE FROM report_evidence WHERE report_id IN (
                        SELECT r.id FROM report r JOIN survey_response s ON s.id = r.survey_response_id
                        WHERE s.survey_id = ?)
                    """, surveyId);
            jdbcTemplate.update("DELETE FROM report WHERE survey_response_id IN "
                    + "(SELECT id FROM survey_response WHERE survey_id = ?)", surveyId);
            jdbcTemplate.update("DELETE FROM survey_response WHERE survey_id = ?", surveyId);
            jdbcTemplate.update("DELETE FROM survey_target_condition WHERE survey_id = ?", surveyId);
            jdbcTemplate.update("DELETE FROM survey WHERE id = ?", surveyId);
        }
        for (UUID userId : users) {
            jdbcTemplate.update("DELETE FROM signup_bonus WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM time_account WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM user_profile WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM users WHERE user_id = ?", userId);
        }
    }

    @Test
    void ownerUploadsReportEvidenceAndSubmitsWithoutMovingHelpTime() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);
        reserve(surveyId, 10, 0);
        long responseId = startSlot(surveyId, participant);
        submit(surveyId, responseId, participant).andExpect(status().isOk());
        long transfers = transferCount(surveyId);
        jdbcTemplate.update("UPDATE survey_response SET submitted_at = now() - interval '7 days' + interval '1 minute' "
                + "WHERE id = ?", responseId);
        when(screenshotStorage.presignReportEvidenceUpload(surveyId, responseId, "image/png"))
                .thenReturn(new SurveyScreenshotUploadResponse("https://example.com/upload", "evidence-1",
                        Map.of(), Instant.now().plusSeconds(300)));

        reportUpload(surveyId, responseId, participant).andExpect(status().isNotFound());
        submitReport(surveyId, responseId, participant, REPORT_BODY).andExpect(status().isNotFound());
        reportUpload(surveyId, responseId, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.objectKey").value("evidence-1"));
        submitReport(surveyId, responseId, owner, REPORT_BODY).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.reportId").isNumber())
                .andExpect(jsonPath("$.data.status").value("PENDING_REVIEW"));
        submitReport(surveyId, responseId, owner, REPORT_BODY).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("RESPONSE_ALREADY_REPORTED"));
        reportUpload(surveyId, responseId, owner).andExpect(status().isConflict());

        assertThat(jdbcTemplate.queryForMap("SELECT reason, reason_other, details, status, processed_by FROM report "
                + "WHERE survey_response_id = ?", responseId)).containsAllEntriesOf(Map.of(
                        "reason", "OTHER", "reason_other", "직접 입력한 사유", "details", "상세 설명",
                        "status", "PENDING_REVIEW")).containsEntry("processed_by", null);
        assertThat(jdbcTemplate.queryForList("""
                SELECT e.object_key FROM report_evidence e JOIN report r ON r.id = e.report_id
                WHERE r.survey_response_id = ?
                """, String.class, responseId)).containsExactlyInAnyOrder("evidence-1", "evidence-2");
        assertThat(transferCount(surveyId)).isEqualTo(transfers);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?",
                Integer.class, participant)).isEqualTo(5);
    }

    @Test
    void rejectsUnconfirmedAndExpiredResponsesAndInvalidReportEvidence() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);
        long responseId = startSlot(surveyId, participant);
        reportUpload(surveyId, responseId, owner).andExpect(status().isNotFound());
        reserve(surveyId, 10, 0);
        submit(surveyId, responseId, participant).andExpect(status().isOk());

        submitReport(surveyId, responseId, owner, """
                {"reason":"NO_ANSWER","evidenceKeys":[]}
                """).andExpect(status().isBadRequest());
        submitReport(surveyId, responseId, owner, """
                {"reason":"OTHER","reasonOther":"  ","evidenceKeys":["evidence-1"]}
                """).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("REPORT_REASON_OTHER_REQUIRED"));
        doThrow(new ApiException(ErrorCode.INVALID_SCREENSHOT)).when(screenshotStorage)
                .validateReportEvidence(surveyId, responseId, "evidence-2");
        submitReport(surveyId, responseId, owner, REPORT_BODY).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SCREENSHOT"));

        jdbcTemplate.update("UPDATE survey_response SET submitted_at = now() - interval '7 days' WHERE id = ?",
                responseId);
        reportUpload(surveyId, responseId, owner).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REPORT_WINDOW_EXPIRED"));
        submitReport(surveyId, responseId, owner, REPORT_BODY).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REPORT_WINDOW_EXPIRED"));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM report WHERE survey_response_id = ?",
                Long.class, responseId)).isZero();
    }

    @Test
    void simultaneousReportsKeepOnlyOneReportAndItsEvidence() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);
        reserve(surveyId, 10, 0);
        long responseId = startSlot(surveyId, participant);
        submit(surveyId, responseId, participant).andExpect(status().isOk());
        CyclicBarrier validationBarrier = new CyclicBarrier(2);
        doAnswer(invocation -> {
            validationBarrier.await(5, TimeUnit.SECONDS);
            return null;
        }).when(screenshotStorage).validateReportEvidence(surveyId, responseId, "evidence-2");

        var results = runTogether(() -> submitReport(surveyId, responseId, owner, REPORT_BODY).andReturn(),
                () -> submitReport(surveyId, responseId, owner, REPORT_BODY).andReturn());

        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsExactlyInAnyOrder(201, 409);
        var conflict = results.stream().filter(result -> result.getResponse().getStatus() == 409).findFirst().orElseThrow();
        assertThat(JsonPath.<String>read(conflict.getResponse().getContentAsString(), "$.error.code"))
                .isEqualTo("RESPONSE_ALREADY_REPORTED");
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM report WHERE survey_response_id = ?",
                Long.class, responseId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM report_evidence e JOIN report r ON r.id = e.report_id
                WHERE r.survey_response_id = ?
                """, Long.class, responseId)).isEqualTo(2);
    }

    @Test
    void showsTheReportInReceivedResponsesAndLetsOnlyTheOwnerOpenItAfterTheDeadline() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);
        long otherSurveyId = survey(owner, 2, 5);
        reserve(surveyId, 10, 0);
        long responseId = startSlot(surveyId, participant);
        jdbcTemplate.update("UPDATE users SET nickname = '참여자' WHERE user_id = ?", participant);
        submit(surveyId, responseId, participant).andExpect(status().isOk());
        when(screenshotStorage.presignView(eq(OBJECT_KEY), any()))
                .thenReturn(new SignedRead("https://example.com/preview", Instant.now().plusSeconds(300)));

        received(surveyId, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responses[0].canReport").value(true))
                .andExpect(jsonPath("$.data.responses[0].reportId").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.data.responses[0].reportStatus").value(Matchers.nullValue()));
        reportDetail(surveyId, responseId, owner).andExpect(status().isNotFound());

        MvcResult submitted = submitReport(surveyId, responseId, owner, REPORT_BODY)
                .andExpect(status().isCreated()).andReturn();
        long reportId = JsonPath.<Number>read(submitted.getResponse().getContentAsString(), "$.data.reportId").longValue();
        received(surveyId, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responses[0].canReport").value(false))
                .andExpect(jsonPath("$.data.responses[0].reportId").value(reportId))
                .andExpect(jsonPath("$.data.responses[0].reportStatus").value("PENDING_REVIEW"));

        jdbcTemplate.update("UPDATE survey_response SET submitted_at = now() - interval '8 days' WHERE id = ?",
                responseId);
        Instant evidenceUrlExpiresAt = Instant.now().plusSeconds(300).truncatedTo(ChronoUnit.SECONDS);
        Duration evidenceUrlTtl = Duration.ofMinutes(5);
        when(screenshotStorage.presignView("evidence-1", evidenceUrlTtl))
                .thenReturn(new SignedRead("https://example.com/report/photo-one", evidenceUrlExpiresAt));
        when(screenshotStorage.presignView("evidence-2", evidenceUrlTtl))
                .thenReturn(new SignedRead("https://example.com/report/photo-two", evidenceUrlExpiresAt));
        reportDetail(surveyId, responseId, owner).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.reportId").value(reportId))
                .andExpect(jsonPath("$.data.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.data.reportedAt").isString())
                .andExpect(jsonPath("$.data.surveyId").value(surveyId))
                .andExpect(jsonPath("$.data.surveyTitle").value("업무 도구 조사"))
                .andExpect(jsonPath("$.data.responseId").value(responseId))
                .andExpect(jsonPath("$.data.nickname").value("참여자"))
                .andExpect(jsonPath("$.data.submittedAt").isString())
                .andExpect(jsonPath("$.data.reclaimedMinutes").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.data.reason").value("OTHER"))
                .andExpect(jsonPath("$.data.reasonOther").value("직접 입력한 사유"))
                .andExpect(jsonPath("$.data.details").value("상세 설명"))
                .andExpect(jsonPath("$.data.evidenceKeys").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.evidenceImages.length()").value(2))
                .andExpect(jsonPath("$.data.evidenceImages[0].url").value("https://example.com/report/photo-one"))
                .andExpect(jsonPath("$.data.evidenceImages[0].expiresAt").value(evidenceUrlExpiresAt.toString()))
                .andExpect(jsonPath("$.data.evidenceImages[0].objectKey").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.evidenceImages[1].url").value("https://example.com/report/photo-two"));
        reportDetail(surveyId, responseId, participant).andExpect(status().isNotFound());
        reportDetail(otherSurveyId, responseId, owner).andExpect(status().isNotFound());
        verify(screenshotStorage).presignView("evidence-1", evidenceUrlTtl);
        verify(screenshotStorage).presignView("evidence-2", evidenceUrlTtl);
    }

    @Test
    void adminListsReportsInReceiptOrderAndCopiesAllMatchingRows() throws Exception {
        UUID admin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id = ?", admin);
        jdbcTemplate.update("UPDATE users SET nickname = 'FormWriter' WHERE user_id = ?", reporter);
        jdbcTemplate.update("UPDATE users SET nickname = 'FormReader' WHERE user_id = ?", respondent);
        long first = fileReport(reporter, respondent);
        long second = fileReport(reporter, respondent);
        long completed = fileReport(reporter, respondent);
        jdbcTemplate.update("UPDATE report SET created_at = TIMESTAMPTZ '2026-12-01 00:00:00Z' WHERE id IN (?, ?)",
                first, second);
        jdbcTemplate.update("""
                UPDATE report SET status = 'REJECTED', processed_by = ?, created_at = TIMESTAMPTZ '2026-11-30 00:00:00Z'
                WHERE id = ?
                """, admin, completed);
        String access = "Bearer " + jwtProvider.issueAccessToken(admin).value();

        mvc.perform(get(ADMIN_REPORTS).header(HttpHeaders.AUTHORIZATION, access)
                        .param("status", "PENDING_REVIEW").param("keyword", " FormWriter ").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.content[0].reportId").value(first))
                .andExpect(jsonPath("$.data.counts.all").value(3))
                .andExpect(jsonPath("$.data.counts.pendingReview").value(2))
                .andExpect(jsonPath("$.data.counts.completed").value(1))
                .andExpect(jsonPath("$.data.hasNext").value(true));
        mvc.perform(get(ADMIN_REPORTS).header(HttpHeaders.AUTHORIZATION, access)
                        .param("status", "PENDING_REVIEW").param("keyword", "formreader").param("size", "1")
                        .param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].reportId").value(second))
                .andExpect(jsonPath("$.data.hasNext").value(false));
        mvc.perform(get(ADMIN_REPORTS).header(HttpHeaders.AUTHORIZATION, access)
                        .param("status", "PENDING_REVIEW").param("keyword", "업무 도구 조사").param("size", "1")
                        .param("all", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].reportId", Matchers.contains((int) first, (int) second)))
                .andExpect(jsonPath("$.data.hasNext").value(false));
        mvc.perform(get(ADMIN_REPORTS).header(HttpHeaders.AUTHORIZATION, access)
                        .param("status", "COMPLETED").param("keyword", "formwriter"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].reportId").value(completed))
                .andExpect(jsonPath("$.data.counts.all").value(3))
                .andExpect(jsonPath("$.data.counts.pendingReview").value(2))
                .andExpect(jsonPath("$.data.counts.completed").value(1));
        mvc.perform(get(ADMIN_REPORTS).header(HttpHeaders.AUTHORIZATION, access).param("keyword", "formwriter"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].reportId").value(completed));
        mvc.perform(get(ADMIN_REPORTS).header(HttpHeaders.AUTHORIZATION, access).param("keyword", "%"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.content").isEmpty())
                .andExpect(jsonPath("$.data.counts.all").value(0))
                .andExpect(jsonPath("$.data.counts.pendingReview").value(0))
                .andExpect(jsonPath("$.data.counts.completed").value(0));
        mvc.perform(get(ADMIN_REPORTS).header(HttpHeaders.AUTHORIZATION, access).param("size", "0"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminOpensReportWithEvidenceAndResponseScreenshot() throws Exception {
        UUID admin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN', nickname = '운영진' WHERE user_id = ?", admin);
        long reportId = fileReport(reporter, respondent);
        Long surveyId = jdbcTemplate.queryForObject("""
                SELECT s.survey_id FROM survey_response s JOIN report r ON r.survey_response_id = s.id WHERE r.id = ?
                """, Long.class, reportId);
        jdbcTemplate.update("""
                UPDATE survey SET min_age = 20, max_age = 29, reward_description = '커피 쿠폰 추첨' WHERE id = ?
                """, surveyId);
        jdbcTemplate.update("""
                INSERT INTO survey_target_condition (survey_id, item, value, created_at, updated_at)
                VALUES (?, 'REGION', 'SEOUL', now(), now())
                """, surveyId);
        Instant expiresAt = Instant.now().plusSeconds(300).truncatedTo(ChronoUnit.SECONDS);
        Duration ttl = Duration.ofMinutes(5);
        when(screenshotStorage.presignView("evidence-1", ttl))
                .thenReturn(new SignedRead("https://example.com/evidence-1", expiresAt));
        when(screenshotStorage.presignView("evidence-2", ttl))
                .thenReturn(new SignedRead("https://example.com/evidence-2", expiresAt));
        when(screenshotStorage.presignView(OBJECT_KEY, ttl))
                .thenReturn(new SignedRead("https://example.com/response-screenshot", expiresAt));

        mvc.perform(get(ADMIN_REPORTS + "/{id}", reportId)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN_REPORTS + "/{id}", reportId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(reporter).value()))
                .andExpect(status().isForbidden());
        String access = "Bearer " + jwtProvider.issueAccessToken(admin).value();
        mvc.perform(get(ADMIN_REPORTS + "/{id}", reportId).header(HttpHeaders.AUTHORIZATION, access))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.report.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.data.reasonOther").value("직접 입력한 사유"))
                .andExpect(jsonPath("$.data.durationMinutes").value(5))
                .andExpect(jsonPath("$.data.externalUrl").value("https://example.com/form"))
                .andExpect(jsonPath("$.data.minAge").value(20))
                .andExpect(jsonPath("$.data.maxAge").value(29))
                .andExpect(jsonPath("$.data.targetConditions.REGION[0]").value("SEOUL"))
                .andExpect(jsonPath("$.data.targetDescription").value("업무 도구를 사용해 본 분"))
                .andExpect(jsonPath("$.data.rewardDescription").value("커피 쿠폰 추첨"))
                .andExpect(jsonPath("$.data.reclaimableMinutes").value(5))
                .andExpect(jsonPath("$.data.evidenceImages[0].url").value("https://example.com/evidence-1"))
                .andExpect(jsonPath("$.data.evidenceImages[1].url").value("https://example.com/evidence-2"))
                .andExpect(jsonPath("$.data.responseScreenshot.url").value("https://example.com/response-screenshot"))
                .andExpect(jsonPath("$.data.responseScreenshot.expiresAt").value(expiresAt.toString()));

        jdbcTemplate.update("UPDATE report SET status = 'RECLAIMED', processed_by = ?, processed_at = now() WHERE id = ?",
                admin, reportId);
        mvc.perform(get(ADMIN_REPORTS + "/{id}", reportId).header(HttpHeaders.AUTHORIZATION, access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.processing.processedBy").value(admin.toString()))
                .andExpect(jsonPath("$.data.processing.processedByNickname").value("운영진"))
                .andExpect(jsonPath("$.data.processing.processedAt").isString())
                .andExpect(jsonPath("$.data.processing.reclaimedMinutes").value(5))
                .andExpect(jsonPath("$.data.processing.returnedToReporter").value(true));
        mvc.perform(get(ADMIN_REPORTS + "/{id}", Long.MAX_VALUE).header(HttpHeaders.AUTHORIZATION, access))
                .andExpect(status().isNotFound());
        respondentReportDetail(reportId, respondent).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.explanation").value(Matchers.nullValue()));
    }

    @Test
    void reportDetailsExposeReclaimedMinutesAndLimitRespondentFields() throws Exception {
        UUID admin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id = ?", admin);
        createOwnerAccount(reporter);
        long surveyId = survey(reporter, 2, 5);
        reserve(surveyId, 10, 0);
        long responseId = startSlot(surveyId, respondent);
        submit(surveyId, responseId, respondent).andExpect(status().isOk());
        MvcResult submitted = submitReport(surveyId, responseId, reporter, REPORT_BODY)
                .andExpect(status().isCreated()).andReturn();
        long reportId = JsonPath.<Number>read(submitted.getResponse().getContentAsString(), "$.data.reportId").longValue();

        mvc.perform(get(RESPONDENT_REPORT, reportId)).andExpect(status().isUnauthorized());
        respondentReportDetail(reportId, respondent).andExpect(status().isNotFound());
        respondentReportDetail(Long.MAX_VALUE, respondent).andExpect(status().isNotFound());

        decideReport(reportId, admin, """
                {"decision":"RECLAIM","explanation":"운영진 회수 설명"}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.processing.reclaimedMinutes").value(5));
        notifications(reporter).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].type").value(
                        Matchers.contains("REPORT_ACCEPTED", "NEW_SURVEY_RESPONSE")))
                .andExpect(jsonPath("$.data.content[0].surveyId").value(surveyId))
                .andExpect(jsonPath("$.data.content[0].responseId").value(responseId));
        MvcResult inbox = notifications(respondent).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].type").value(Matchers.contains("RESPONSE_RECLAIMED")))
                .andExpect(jsonPath("$.data.content[0].reportId").value(reportId))
                .andExpect(jsonPath("$.data.content[0].responseId").value(Matchers.nullValue()))
                .andReturn();
        long linkedReportId = JsonPath.<Number>read(inbox.getResponse().getContentAsString(),
                "$.data.content[0].reportId").longValue();
        respondentReportDetail(reportId, reporter).andExpect(status().isNotFound());
        MvcResult detail = respondentReportDetail(linkedReportId, respondent).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.reportId").value(reportId))
                .andExpect(jsonPath("$.data.status").value("RECLAIMED"))
                .andExpect(jsonPath("$.data.reportedAt").isString())
                .andExpect(jsonPath("$.data.surveyTitle").value("업무 도구 조사"))
                .andExpect(jsonPath("$.data.submittedAt").isString())
                .andExpect(jsonPath("$.data.reclaimedMinutes").value(5))
                .andExpect(jsonPath("$.data.reason").value("OTHER"))
                .andExpect(jsonPath("$.data.explanation").value("운영진 회수 설명"))
                .andReturn();
        Map<String, Object> data = JsonPath.read(detail.getResponse().getContentAsString(), "$.data");
        assertThat(data).containsOnlyKeys("reportId", "status", "reportedAt", "surveyTitle", "submittedAt",
                "reclaimedMinutes", "reason", "explanation");

        when(screenshotStorage.presignView(any(), eq(Duration.ofMinutes(5))))
                .thenReturn(new SignedRead("https://example.com/evidence", Instant.now().plusSeconds(300)));
        reportDetail(surveyId, responseId, reporter).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RECLAIMED"))
                .andExpect(jsonPath("$.data.reclaimedMinutes").value(5))
                .andExpect(jsonPath("$.data.explanation").doesNotHaveJsonPath());
        reportDetail(surveyId, responseId, respondent).andExpect(status().isNotFound());
    }

    @Test
    void adminReclaimsPaidMinutesOnceEvenWhenTheRespondentAlreadySpentThem() throws Exception {
        UUID firstAdmin = member("ACTIVE");
        UUID secondAdmin = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id IN (?, ?)", firstAdmin, secondAdmin);
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        createOwnerAccount(reporter);
        long reportId = fileReport(reporter, respondent, 7, 3);
        jdbcTemplate.update("UPDATE time_account SET balance = 2, bonus_balance = 5 WHERE user_id = ?", respondent);

        String body = """
                {"decision":"RECLAIM","explanation":"  대상 조건 불일치  "}
                """;
        List<MvcResult> results = runTogether(() -> decideReport(reportId, firstAdmin, body).andReturn(),
                () -> decideReport(reportId, secondAdmin, body).andReturn());
        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsExactlyInAnyOrder(200, 409);
        MvcResult success = results.stream().filter(result -> result.getResponse().getStatus() == 200)
                .findFirst().orElseThrow();
        String decision = success.getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(decision, "$.data.status")).isEqualTo("RECLAIMED");
        assertThat(JsonPath.<String>read(decision, "$.data.processing.reclaimExplanation")).isEqualTo("대상 조건 불일치");
        assertThat(JsonPath.<Integer>read(decision, "$.data.processing.reclaimedMinutes")).isEqualTo(5);
        assertThat(jdbcTemplate.queryForObject("SELECT processed_by FROM report WHERE id = ?", UUID.class, reportId))
                .isIn(firstAdmin, secondAdmin);
        assertThat(jdbcTemplate.queryForObject("SELECT processed_at FROM report WHERE id = ?", OffsetDateTime.class, reportId))
                .isNotNull();
        assertThat(jdbcTemplate.queryForMap("SELECT balance, bonus_balance FROM time_account WHERE user_id = ?", reporter))
                .containsEntry("balance", 5L).containsEntry("bonus_balance", 0);
        assertThat(jdbcTemplate.queryForMap("SELECT balance, bonus_balance FROM time_account WHERE user_id = ?", respondent))
                .containsEntry("balance", -3L).containsEntry("bonus_balance", 5);
        assertThat(jdbcTemplate.queryForList("""
                SELECT t.amount FROM time_transaction t JOIN time_transfer f ON f.id = t.time_transfer_id
                JOIN report r ON r.survey_response_id = f.response_id
                WHERE r.id = ? AND f.type = 'SURVEY_RESPONSE_RECLAIMED' ORDER BY t.amount
                """, Integer.class, reportId)).containsExactly(-5, 5);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT s.status FROM survey_response s JOIN report r ON r.survey_response_id = s.id WHERE r.id = ?
                """, String.class, reportId)).isEqualTo("CONFIRMED");
        notifications(reporter).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].type").value(
                        Matchers.contains("REPORT_ACCEPTED", "NEW_SURVEY_RESPONSE")));
        notifications(respondent).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].type").value(Matchers.contains("RESPONSE_RECLAIMED")));
    }

    @Test
    void adminCancelsFromOperatorAccountAndKeepsTheReportedReturn() throws Exception {
        UUID originalAdmin = member("ACTIVE");
        UUID cancelingAdmin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id IN (?, ?)", originalAdmin, cancelingAdmin);
        createOwnerAccount(reporter);
        long reportId = fileReport(reporter, respondent);
        mvc.perform(post(CANCEL_REPORT, reportId)).andExpect(status().isUnauthorized());
        cancelReport(reportId, reporter, CANCEL_FROM_OPERATOR).andExpect(status().isForbidden());
        cancelReport(reportId, cancelingAdmin, "{}").andExpect(status().isBadRequest());
        cancelReport(Long.MAX_VALUE, cancelingAdmin, CANCEL_FROM_OPERATOR).andExpect(status().isNotFound());
        cancelReport(reportId, cancelingAdmin, CANCEL_FROM_OPERATOR).andExpect(status().isConflict());
        decideReport(reportId, originalAdmin, "{\"decision\":\"RECLAIM\"}").andExpect(status().isOk());
        long issuerBalance = jdbcTemplate.queryForObject(
                "SELECT balance FROM time_account WHERE owner_type = 'BONUS_ISSUER'", Long.class);

        cancelReport(reportId, cancelingAdmin, CANCEL_FROM_OPERATOR).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.status").value("CANCELED"))
                .andExpect(jsonPath("$.data.processing.processedBy").value(originalAdmin.toString()))
                .andExpect(jsonPath("$.data.processing.canceledBy").value(cancelingAdmin.toString()))
                .andExpect(jsonPath("$.data.processing.canceledAt").isString())
                .andExpect(jsonPath("$.data.processing.reclaimedMinutes").value(5))
                .andExpect(jsonPath("$.data.processing.reporterDebitedMinutes").value(0));
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE owner_type = 'BONUS_ISSUER'",
                Long.class)).isEqualTo(issuerBalance - 5);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?", Long.class,
                reporter)).isEqualTo(5);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?", Long.class,
                respondent)).isEqualTo(5);
        notifications(reporter).andExpect(jsonPath("$.data.content[*].type",
                Matchers.contains("REPORT_ACCEPTED", "NEW_SURVEY_RESPONSE")));
        MvcResult inbox = notifications(respondent).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].type", Matchers.contains("RESPONSE_RECLAIMED")))
                .andReturn();
        long linkedReportId = JsonPath.<Number>read(inbox.getResponse().getContentAsString(),
                "$.data.content[0].reportId").longValue();
        MvcResult detail = respondentReportDetail(linkedReportId, respondent).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.reportId").value(reportId))
                .andExpect(jsonPath("$.data.status").value("CANCELED"))
                .andExpect(jsonPath("$.data.reclaimedMinutes").value(5))
                .andReturn();
        Map<String, Object> data = JsonPath.read(detail.getResponse().getContentAsString(), "$.data");
        assertThat(data).containsOnlyKeys("reportId", "status", "reportedAt", "surveyTitle", "submittedAt",
                "reclaimedMinutes", "reason", "explanation");
        respondentReportDetail(linkedReportId, reporter).andExpect(status().isNotFound());
        mvc.perform(get(ADMIN_REPORTS).param("status", "COMPLETED").param("all", "true")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(cancelingAdmin).value()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.content[*].status", Matchers.hasItem("CANCELED")));
    }

    @Test
    void concurrentReportCancellationsDebitTheReporterOnlyOnce() throws Exception {
        UUID admin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id = ?", admin);
        createOwnerAccount(reporter);
        long reportId = fileReport(reporter, respondent);
        decideReport(reportId, admin, "{\"decision\":\"RECLAIM\"}").andExpect(status().isOk());
        jdbcTemplate.update("UPDATE time_account SET balance = 1, bonus_balance = 8 WHERE user_id = ?", reporter);

        List<MvcResult> results = runTogether(() -> cancelReport(reportId, admin, CANCEL_FROM_REPORTER).andReturn(),
                () -> cancelReport(reportId, admin, CANCEL_FROM_REPORTER).andReturn());
        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsExactlyInAnyOrder(200, 409);
        assertThat(jdbcTemplate.queryForMap("SELECT balance, bonus_balance FROM time_account WHERE user_id = ?", reporter))
                .containsEntry("balance", -4L).containsEntry("bonus_balance", 8);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?", Long.class,
                respondent)).isEqualTo(5);
        assertThat(jdbcTemplate.queryForList("""
                SELECT t.amount FROM time_transaction t JOIN time_transfer f ON f.id = t.time_transfer_id
                JOIN report r ON r.survey_response_id = f.response_id
                WHERE r.id = ? AND f.type = 'SURVEY_REPORT_CANCELED' ORDER BY t.amount
                """, Integer.class, reportId)).containsExactly(-5, 5);
        long responseId = jdbcTemplate.queryForObject("SELECT survey_response_id FROM report WHERE id = ?", Long.class,
                reportId);
        long surveyId = jdbcTemplate.queryForObject("SELECT survey_id FROM survey_response WHERE id = ?", Long.class,
                responseId);
        when(screenshotStorage.presignView(any(), any()))
                .thenReturn(new SignedRead("https://example.com/evidence", Instant.now().plusSeconds(300)));
        reportDetail(surveyId, responseId, reporter).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"))
                .andExpect(jsonPath("$.data.reclaimedMinutes").value(5))
                .andExpect(jsonPath("$.data.reporterDebitedMinutes").value(5));
        notifications(reporter)
                .andExpect(jsonPath("$.data.content[*].type",
                        Matchers.contains("REPORT_CANCELED", "REPORT_ACCEPTED", "NEW_SURVEY_RESPONSE")))
                .andExpect(jsonPath("$.data.content[0].surveyId").value(surveyId))
                .andExpect(jsonPath("$.data.content[0].responseId").value(responseId));
        notifications(respondent).andExpect(jsonPath("$.data.content[*].type", Matchers.contains("RESPONSE_RECLAIMED")));
        assertThat(jdbcTemplate.queryForObject("""
                SELECT event_key FROM notification WHERE recipient_id = ? AND type = 'REPORT_CANCELED'
                """, String.class, reporter)).isEqualTo(Long.toString(reportId));
    }

    @Test
    void rollsBackTheCancellationNotificationWithTheDebit() throws Exception {
        UUID admin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id = ?", admin);
        createOwnerAccount(reporter);
        long reportId = fileReport(reporter, respondent);
        decideReport(reportId, admin, "{\"decision\":\"RECLAIM\"}").andExpect(status().isOk());

        transactionTemplate.executeWithoutResult(transaction -> {
            adminService.cancelReport(reportId, admin,
                    new AdminReportCancelRequest(AdminReportCancelRequest.FundingSource.REPORTER_ACCOUNT));
            assertThat(jdbcTemplate.queryForObject("""
                    SELECT count(*) FROM notification WHERE recipient_id = ? AND type = 'REPORT_CANCELED'
                    """, Long.class, reporter)).isEqualTo(1);
            transaction.setRollbackOnly();
        });

        notifications(reporter).andExpect(jsonPath("$.data.content[*].type",
                Matchers.contains("REPORT_ACCEPTED", "NEW_SURVEY_RESPONSE")));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM report WHERE id = ?", String.class, reportId))
                .isEqualTo("RECLAIMED");
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?", Long.class,
                reporter)).isEqualTo(5L);
    }

    @Test
    void failedReportCancellationRollsBackTheDebitAndStateChange() throws Exception {
        UUID admin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id = ?", admin);
        createOwnerAccount(reporter);
        long reportId = fileReport(reporter, respondent);
        decideReport(reportId, admin, "{\"decision\":\"RECLAIM\"}").andExpect(status().isOk());
        jdbcTemplate.update("UPDATE time_account SET balance = ? WHERE user_id = ?", Integer.MAX_VALUE, respondent);

        cancelReport(reportId, admin, CANCEL_FROM_REPORTER).andExpect(status().isInternalServerError());

        assertThat(jdbcTemplate.queryForMap("SELECT status, canceled_at, reporter_debited_minutes FROM report WHERE id = ?",
                reportId)).containsEntry("status", "RECLAIMED").containsEntry("canceled_at", null)
                .containsEntry("reporter_debited_minutes", null);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?", Long.class,
                reporter)).isEqualTo(5L);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM time_transfer f JOIN report r ON r.survey_response_id = f.response_id
                WHERE r.id = ? AND f.type = 'SURVEY_REPORT_CANCELED'
                """, Long.class, reportId)).isZero();
    }

    @Test
    void adminRejectsWithoutMovingTimeAndCannotDecideAgain() throws Exception {
        UUID admin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN', nickname = '처리운영진' WHERE user_id = ?", admin);
        long reportId = fileReport(reporter, respondent);
        String body = """
                {"decision":"REJECT"}
                """;
        decideReport(reportId, reporter, body).andExpect(status().isForbidden());
        decideReport(reportId, admin, "{}").andExpect(status().isBadRequest());
        decideReport(Long.MAX_VALUE, admin, body).andExpect(status().isNotFound());
        decideReport(reportId, admin, body).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.status").value("REJECTED"))
                .andExpect(jsonPath("$.data.processing.processedByNickname").value("처리운영진"))
                .andExpect(jsonPath("$.data.processing.processedAt").isString())
                .andExpect(jsonPath("$.data.processing.returnedToReporter").value(false));
        respondentReportDetail(reportId, respondent).andExpect(status().isNotFound());
        decideReport(reportId, admin, body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REPORT_ALREADY_PROCESSED"));
        cancelReport(reportId, admin, CANCEL_FROM_OPERATOR).andExpect(status().isConflict());
        long responseId = jdbcTemplate.queryForObject("SELECT survey_response_id FROM report WHERE id = ?",
                Long.class, reportId);
        notifications(reporter).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].type").value(
                        Matchers.contains("REPORT_REJECTED", "NEW_SURVEY_RESPONSE")))
                .andExpect(jsonPath("$.data.content[0].responseId").value(responseId));
        notifications(respondent).andExpect(status().isOk()).andExpect(jsonPath("$.data.content").isEmpty());
        assertThat(jdbcTemplate.queryForList("""
                SELECT f.type FROM time_transfer f JOIN report r ON r.survey_response_id = f.response_id WHERE r.id = ?
                """, String.class, reportId)).containsExactly("SURVEY_RESPONSE_CONFIRMED");
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?", Integer.class,
                respondent)).isEqualTo(5);
    }

    @Test
    void adminReclaimFailureRollsBackBalancesAndReportDecision() throws Exception {
        UUID admin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id = ?", admin);
        createOwnerAccount(reporter);
        long reportId = fileReport(reporter, respondent);
        jdbcTemplate.update("UPDATE time_account SET balance = ? WHERE user_id = ?", Integer.MAX_VALUE, reporter);

        decideReport(reportId, admin, """
                {"decision":"RECLAIM"}
                """).andExpect(status().isInternalServerError());

        assertThat(jdbcTemplate.queryForMap("SELECT status, processed_at, processed_by FROM report WHERE id = ?", reportId))
                .containsEntry("status", "PENDING_REVIEW")
                .containsEntry("processed_at", null).containsEntry("processed_by", null);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?", Integer.class,
                respondent)).isEqualTo(5);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?", Integer.class,
                reporter)).isEqualTo(Integer.MAX_VALUE);
        assertThat(jdbcTemplate.queryForList("""
                SELECT f.type FROM time_transfer f JOIN report r ON r.survey_response_id = f.response_id WHERE r.id = ?
                """, String.class, reportId)).containsExactly("SURVEY_RESPONSE_CONFIRMED");
    }

    @Test
    void rollsBackReportNotificationsWithTheDecision() throws Exception {
        UUID admin = member("ACTIVE");
        UUID reporter = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        createOwnerAccount(reporter);
        long reportId = fileReport(reporter, respondent);

        transactionTemplate.executeWithoutResult(transaction -> {
            var request = new AdminReportDecisionRequest(AdminReportDecisionRequest.Decision.RECLAIM, null);
            adminService.decideReport(reportId, admin, request);
            assertThat(jdbcTemplate.queryForList("""
                    SELECT type FROM notification WHERE recipient_id IN (?, ?) ORDER BY id
                    """, String.class, reporter, respondent))
                    .containsExactly("NEW_SURVEY_RESPONSE", "REPORT_ACCEPTED", "RESPONSE_RECLAIMED");
            transaction.setRollbackOnly();
        });

        notifications(reporter).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].type").value(Matchers.contains("NEW_SURVEY_RESPONSE")));
        notifications(respondent).andExpect(status().isOk()).andExpect(jsonPath("$.data.content").isEmpty());
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM report WHERE id = ?", String.class, reportId))
                .isEqualTo("PENDING_REVIEW");
    }

    @Test
    void adminReportSwaggerDocumentsBothRoutesAndBearerAuthentication() throws Exception {
        String listOperation = "$.paths['/api/v1/admin/reports'].get";
        String detailOperation = "$.paths['/api/v1/admin/reports/{reportId}'].get";
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath(listOperation + ".tags[0]").value("Admin"))
                .andExpect(jsonPath(listOperation + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(listOperation + ".parameters[?(@.name == 'all')].description")
                        .value(Matchers.contains(Matchers.containsString("전체 복사"))))
                .andExpect(jsonPath(detailOperation + ".summary").value("어드민 신고 상세 조회"))
                .andExpect(jsonPath(detailOperation + ".responses['404'].description").value("신고를 찾을 수 없습니다."));
    }

    @Test
    void swaggerDocumentsTheReportStatusesAndTheirDisplayLabels() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.components.schemas.ReportStatus.enum", Matchers.containsInAnyOrder(
                        "PENDING_REVIEW", "RECLAIMED", "REJECTED", "CANCELED")))
                .andExpect(jsonPath("$.components.schemas.ReportStatus.description", Matchers.allOf(
                        Matchers.containsString("확인 대기"), Matchers.containsString("반환 완료"),
                        Matchers.containsString("회수"), Matchers.containsString("반려"),
                        Matchers.containsString("신고 취소"))));
    }

    @Test
    void reopensAValidSlotWithoutExtendingItAndCanStartAgainAfterExpiry() throws Exception {
        long surveyId = survey(member("ACTIVE"), 1, 1);
        UUID participant = member("ACTIVE");
        long firstId = responseId(start(surveyId, participant).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.externalUrl").value("https://example.com/form"))
                .andExpect(jsonPath("$.data.expiresAt").doesNotExist()).andReturn());
        OffsetDateTime startedAt = jdbcTemplate.queryForObject(
                "SELECT started_at FROM survey_response WHERE id = ?", OffsetDateTime.class, firstId);
        OffsetDateTime expiresAt = expiresAt(firstId);
        assertThat(expiresAt).isEqualTo(startedAt.plusMinutes(5));

        start(surveyId, participant).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responseId").value(firstId));
        assertThat(expiresAt(firstId)).isEqualTo(expiresAt);
        assertThat(slotCount(surveyId)).isEqualTo(1);

        jdbcTemplate.update("UPDATE survey_response SET started_at = now() - interval '5 minutes', expires_at = now() "
                + "WHERE id = ?", firstId);
        jdbcTemplate.update("UPDATE survey SET duration_minutes = 6 WHERE id = ?", surveyId);
        long nextId = responseId(start(surveyId, participant).andExpect(status().isOk()).andReturn());
        assertThat(nextId).isNotEqualTo(firstId);
        assertThat(slotCount(surveyId)).isEqualTo(2);
        OffsetDateTime nextStartedAt = jdbcTemplate.queryForObject(
                "SELECT started_at FROM survey_response WHERE id = ?", OffsetDateTime.class, nextId);
        assertThat(expiresAt(nextId)).isEqualTo(nextStartedAt.plusMinutes(12));
    }

    @Test
    void showsConfirmedResponsesToTheOwnerAndTracksNewSubmissionsBetweenVisits() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        UUID withdrawn = member("ACTIVE");
        UUID rejectedParticipant = member("ACTIVE");
        long surveyId = survey(owner, 4, 5);
        long pendingSlot = startSlot(surveyId, participant);
        long oldSlot = startSlot(surveyId, withdrawn);
        long rejectedSlot = startSlot(surveyId, rejectedParticipant);
        reserve(surveyId, 20, 0);
        jdbcTemplate.update("UPDATE users SET status = 'WITHDRAWN', nickname = '이전닉네임' WHERE user_id = ?", withdrawn);
        jdbcTemplate.update("UPDATE users SET nickname = '참여자' WHERE user_id = ?", participant);
        jdbcTemplate.update("""
                UPDATE survey_response
                SET status = 'CONFIRMED', submitted_at = now() - interval '31 days', screenshot_key = 'old-image'
                WHERE id = ?
                """, oldSlot);
        jdbcTemplate.update("UPDATE survey_response SET status = 'REJECTED', submitted_at = now() WHERE id = ?",
                rejectedSlot);
        Instant signedExpiry = Instant.now().plusSeconds(300).truncatedTo(ChronoUnit.SECONDS);
        when(screenshotStorage.presignView(eq(OBJECT_KEY), any()))
                .thenReturn(new SignedRead("https://example.com/preview", signedExpiry));

        mvc.perform(get(RECEIVED, surveyId)).andExpect(status().isUnauthorized());
        received(surveyId, participant).andExpect(status().isNotFound());
        received(surveyId, owner).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.recruitment.confirmedCount").value(1))
                .andExpect(jsonPath("$.data.recruitment.inProgressCount").value(1))
                .andExpect(jsonPath("$.data.responses.length()").value(1))
                .andExpect(jsonPath("$.data.responses[0].responseId").value(oldSlot))
                .andExpect(jsonPath("$.data.responses[0].nickname").value("탈퇴한 사용자"))
                .andExpect(jsonPath("$.data.responses[0].newResponse").value(true))
                .andExpect(jsonPath("$.data.responses[0].screenshotUrl").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.data.responses[0].canReport").value(false))
                .andExpect(jsonPath("$.data.responses[0].reportId").value(Matchers.nullValue()));
        verifyNoInteractions(screenshotStorage);

        submit(surveyId, pendingSlot, participant).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        received(surveyId, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recruitment.confirmedCount").value(2))
                .andExpect(jsonPath("$.data.responses.length()").value(2))
                .andExpect(jsonPath("$.data.responses[0].responseId").value(pendingSlot))
                .andExpect(jsonPath("$.data.responses[0].nickname").value("참여자"))
                .andExpect(jsonPath("$.data.responses[0].perceivedDuration").value("ABOUT_THE_SAME"))
                .andExpect(jsonPath("$.data.responses[0].newResponse").value(true))
                .andExpect(jsonPath("$.data.responses[0].screenshotUrl").value("https://example.com/preview"))
                .andExpect(jsonPath("$.data.responses[0].screenshotUrlExpiresAt").isString())
                .andExpect(jsonPath("$.data.responses[0].screenshotKey").doesNotExist())
                .andExpect(jsonPath("$.data.responses[1].newResponse").value(false));
        received(surveyId, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responses[0].newResponse").value(false));
        screenshot(surveyId, oldSlot, owner).andExpect(status().isNotFound());
    }

    @Test
    void aSlowerListRequestDoesNotBlockSubmissionOrMoveTheViewedResponseBack() throws Exception {
        UUID owner = member("ACTIVE");
        UUID firstParticipant = member("ACTIVE");
        UUID secondParticipant = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);
        long pendingSlot = startSlot(surveyId, secondParticipant);
        long firstSlot = startSlot(surveyId, firstParticipant);
        reserve(surveyId, 10, 0);
        String firstImageKey = "first-screenshot";
        jdbcTemplate.update("""
                UPDATE survey_response
                SET status = 'CONFIRMED', submitted_at = now() - interval '1 minute', screenshot_key = ?
                WHERE id = ?
                """, firstImageKey, firstSlot);

        var preparingFirstList = new CountDownLatch(1);
        var finishFirstList = new CountDownLatch(1);
        var preview = new SignedRead("https://example.com/preview", Instant.now().plusSeconds(300));
        when(screenshotStorage.presignView(eq(firstImageKey), any())).thenAnswer(invocation -> {
            preparingFirstList.countDown();
            assertThat(finishFirstList.await(10, TimeUnit.SECONDS)).isTrue();
            return preview;
        }).thenReturn(preview);
        when(screenshotStorage.presignView(eq(OBJECT_KEY), any())).thenReturn(preview);

        try (var executor = Executors.newSingleThreadExecutor()) {
            var firstList = executor.submit(() -> received(surveyId, owner)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.responses.length()").value(1))
                    .andExpect(jsonPath("$.data.responses[0].responseId").value(firstSlot))
                    .andReturn());
            try {
                assertThat(preparingFirstList.await(5, TimeUnit.SECONDS)).isTrue();
                submit(surveyId, pendingSlot, secondParticipant).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
                received(surveyId, owner).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.responses[0].responseId").value(pendingSlot))
                        .andExpect(jsonPath("$.data.responses[0].newResponse").value(true));
            } finally {
                finishFirstList.countDown();
            }
            firstList.get(5, TimeUnit.SECONDS);
        }

        received(surveyId, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responses[0].responseId").value(pendingSlot))
                .andExpect(jsonPath("$.data.responses[0].newResponse").value(false));
    }

    @Test
    void onlyIssuesScreenshotUrlsForAConfirmedResponseInAnOwnedSurvey() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);
        long otherSurvey = survey(owner, 1, 5);
        long responseId = startSlot(surveyId, participant);
        screenshot(surveyId, responseId, owner).andExpect(status().isNotFound());
        verifyNoInteractions(screenshotStorage);

        jdbcTemplate.update("""
                UPDATE survey_response SET status = 'CONFIRMED', submitted_at = now(), screenshot_key = ? WHERE id = ?
                """, OBJECT_KEY, responseId);
        screenshot(surveyId, responseId, participant).andExpect(status().isNotFound());
        screenshot(otherSurvey, responseId, owner).andExpect(status().isNotFound());
        verifyNoInteractions(screenshotStorage);

        Instant expiresAt = Instant.now().plusSeconds(300).truncatedTo(ChronoUnit.SECONDS);
        when(screenshotStorage.presignView(eq(OBJECT_KEY), any()))
                .thenReturn(new SignedRead("https://example.com/view", expiresAt));
        when(screenshotStorage.presignDownload(eq(OBJECT_KEY), any(), eq(responseId)))
                .thenReturn(new SignedRead("https://example.com/save", expiresAt.plusSeconds(1)));
        screenshot(surveyId, responseId, owner).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.viewUrl").value("https://example.com/view"))
                .andExpect(jsonPath("$.data.downloadUrl").value("https://example.com/save"))
                .andExpect(jsonPath("$.data.expiresAt").value(expiresAt.toString()));
    }

    @Test
    void checksAuthenticationAndEligibilityBeforeReturningTheLink() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);

        mvc.perform(post(START, surveyId)).andExpect(status().isUnauthorized());
        start(surveyId, member("PENDING")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("PROFILE_REQUIRED"));
        start(surveyId, owner).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("OWN_SURVEY"));
        start(Long.MAX_VALUE, participant).andExpect(status().isNotFound());

        jdbcTemplate.update("""
                INSERT INTO survey_target_condition (survey_id, item, value, created_at, updated_at)
                VALUES (?, 'REGION', 'BUSAN', now(), now())
                """, surveyId);
        start(surveyId, participant).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("PROFILE_MISMATCH"))
                .andExpect(jsonPath("$.data.externalUrl").doesNotExist());
        assertThat(slotCount(surveyId)).isZero();

        jdbcTemplate.update("UPDATE user_profile SET region = 'BUSAN' WHERE user_id = ?", participant);
        start(surveyId, participant).andExpect(status().isOk());
        jdbcTemplate.update("UPDATE survey_response SET status = 'CONFIRMED' WHERE survey_id = ?", surveyId);
        start(surveyId, participant).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ALREADY_RESPONDED"));
        jdbcTemplate.update("UPDATE survey SET target_count = 1 WHERE id = ?", surveyId);
        start(surveyId, member("ACTIVE")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("SURVEY_CLOSED"));
        assertThat(slotCount(surveyId)).isEqualTo(1);
    }

    @Test
    void onlyOneParticipantCanAcquireTheLastSlotConcurrently() throws Exception {
        long surveyId = survey(member("ACTIVE"), 1, 5);
        List<MvcResult> results = startTogether(surveyId, member("ACTIVE"), member("ACTIVE"));

        assertThat(results).extracting(result -> result.getResponse().getStatus())
                .containsExactlyInAnyOrder(200, 409);
        MvcResult rejected = results.stream().filter(result -> result.getResponse().getStatus() == 409)
                .findFirst().orElseThrow();
        assertThat(JsonPath.<String>read(rejected.getResponse().getContentAsString(), "$.error.code"))
                .isEqualTo("NO_SLOT_AVAILABLE");
        assertThat(slotCount(surveyId)).isEqualTo(1);
    }

    @Test
    void concurrentRequestsFromTheSameUserReturnTheSameSlot() throws Exception {
        long surveyId = survey(member("ACTIVE"), 2, 5);
        UUID participant = member("ACTIVE");
        List<MvcResult> results = startTogether(surveyId, participant, participant);

        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsExactly(200, 200);
        assertThat(responseId(results.getFirst())).isEqualTo(responseId(results.getLast()));
        assertThat(slotCount(surveyId)).isEqualTo(1);
    }

    @Test
    void issuesScreenshotUploadForAnOwnedSlotEvenAfterItsExpiryWhileTheSurveyIsOpen() throws Exception {
        long surveyId = survey(member("ACTIVE"), 1, 5);
        UUID participant = member("ACTIVE");
        long responseId = responseId(start(surveyId, participant).andExpect(status().isOk()).andReturn());
        jdbcTemplate.update("UPDATE survey_response SET started_at = now() - interval '15 minutes', expires_at = now() "
                + "WHERE id = ?", responseId);
        when(screenshotStorage.presignUpload(surveyId, responseId, "image/png")).thenReturn(
                new SurveyScreenshotUploadResponse("https://example.com/upload", "screenshot-key",
                        Map.of("if-none-match", "*"), Instant.now().plusSeconds(300)));

        upload(surveyId, responseId, participant, "image/png", 10 * 1024 * 1024)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.uploadUrl").value("https://example.com/upload"))
                .andExpect(jsonPath("$.data.objectKey").value("screenshot-key"))
                .andExpect(jsonPath("$.data.headers['if-none-match']").value("*"));
        assertThat(slotCount(surveyId)).isEqualTo(1);
    }

    @Test
    void rejectsUnauthorizedInvalidOrIneligibleScreenshotUploadRequestsBeforeSigning() throws Exception {
        UUID author = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(author, 1, 5);
        long otherSurveyId = survey(author, 1, 5);
        long responseId = responseId(start(surveyId, participant).andExpect(status().isOk()).andReturn());

        mvc.perform(post(UPLOAD, surveyId, responseId)).andExpect(status().isUnauthorized());
        upload(surveyId, responseId, author, "image/png", 500).andExpect(status().isNotFound());
        upload(otherSurveyId, responseId, participant, "image/png", 500).andExpect(status().isNotFound());
        upload(surveyId, responseId, participant, "image/gif", 500).andExpect(status().isBadRequest());
        upload(surveyId, responseId, participant, "image/png", 10 * 1024 * 1024 + 1)
                .andExpect(status().isBadRequest());

        jdbcTemplate.update("UPDATE survey_response SET status = 'CONFIRMED' WHERE id = ?", responseId);
        upload(surveyId, responseId, participant, "image/png", 500).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ALREADY_RESPONDED"));
        verifyNoInteractions(screenshotStorage);
    }

    @Test
    void simultaneousSubmissionsPayOnceAndCloseTheSurveyWhenTheGoalIsReached() throws Exception {
        long surveyId = survey(member("ACTIVE"), 1, 5);
        reserve(surveyId, 3, 2);
        UUID participant = member("ACTIVE");
        long slot = startSlot(surveyId, participant);

        List<MvcResult> results = runTogether(() -> submit(surveyId, slot, participant).andReturn(),
                () -> submit(surveyId, slot, participant).andReturn());

        for (MvcResult result : results) {
            assertThat(result.getResponse().getStatus()).isEqualTo(200);
            String body = result.getResponse().getContentAsString();
            assertThat(JsonPath.<String>read(body, "$.data.status")).isEqualTo("CONFIRMED");
            assertThat(JsonPath.<Integer>read(body, "$.data.paidMinutes")).isEqualTo(5);
            assertThat(JsonPath.<Integer>read(body, "$.data.balanceMinutes")).isEqualTo(5);
            assertThat(JsonPath.<Integer>read(body, "$.data.confirmedResponseCount")).isEqualTo(1);
        }
        verify(screenshotStorage, times(1)).validateUploadedObject(surveyId, slot, OBJECT_KEY);
        assertThat(transferCount(surveyId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForList("SELECT type FROM notification WHERE survey_id = ? ORDER BY id",
                String.class, surveyId)).containsExactly("NEW_SURVEY_RESPONSE", "SURVEY_GOAL_REACHED");
        assertThat(jdbcTemplate.queryForMap("""
                SELECT status, screenshot_key, perceived_duration, actual_duration_seconds
                FROM survey_response WHERE id = ?
                """, slot)).containsEntry("status", "CONFIRMED").containsEntry("screenshot_key", OBJECT_KEY)
                .containsEntry("perceived_duration", "ABOUT_THE_SAME")
                .hasEntrySatisfying("actual_duration_seconds",
                        seconds -> assertThat((Long) seconds).isNotNegative());
        assertThat(jdbcTemplate.queryForObject("""
                SELECT status FROM survey WHERE id = ? AND closed_at IS NOT NULL
                """, String.class, surveyId)).isEqualTo("GOAL_REACHED");
        assertThat(jdbcTemplate.queryForList("""
                SELECT a.owner_type, t.amount, t.bonus_amount, t.balance_after
                FROM time_transaction t JOIN time_transfer f ON f.id = t.time_transfer_id
                JOIN time_account a ON a.id = t.time_account_id WHERE f.response_id = ? ORDER BY a.owner_type
                """, slot)).containsExactly(
                Map.of("owner_type", "SURVEY", "amount", -3, "bonus_amount", -2, "balance_after", 0L),
                Map.of("owner_type", "USER", "amount", 5, "bonus_amount", 0, "balance_after", 5L));
    }

    @Test
    void simultaneousSubmissionsToDifferentSurveysReturnConsecutiveConfirmedCounts() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long firstSurvey = survey(owner, 1, 5);
        long secondSurvey = survey(owner, 1, 5);
        reserve(firstSurvey, 5, 0);
        reserve(secondSurvey, 5, 0);
        long firstSlot = startSlot(firstSurvey, participant);
        long secondSlot = startSlot(secondSurvey, participant);

        List<MvcResult> results = runTogether(
                () -> submit(firstSurvey, firstSlot, participant).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("CONFIRMED")).andReturn(),
                () -> submit(secondSurvey, secondSlot, participant).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("CONFIRMED")).andReturn());

        List<Integer> counts = new ArrayList<>();
        for (MvcResult result : results) {
            counts.add(JsonPath.read(result.getResponse().getContentAsString(), "$.data.confirmedResponseCount"));
        }
        assertThat(counts).containsExactlyInAnyOrder(1, 2);

        submit(firstSurvey, firstSlot, participant).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.confirmedResponseCount").value(2));
        assertThat(transferCount(firstSurvey)).isEqualTo(1);
    }

    @Test
    void notificationSwaggerDocumentsTheThreeRoutesAndBearerAuthentication() throws Exception {
        String list = "$.paths['/api/v1/notifications'].get";
        String unread = "$.paths['/api/v1/notifications/unread'].get";
        String read = "$.paths['/api/v1/notifications/{notificationId}/read'].patch";
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath(list + ".summary").value("내 알림 목록 조회"))
                .andExpect(jsonPath(list + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(list + ".parameters[*].name", Matchers.containsInAnyOrder("cursor", "size")))
                .andExpect(jsonPath(unread + ".summary").value("읽지 않은 알림 여부 조회"))
                .andExpect(jsonPath(unread + ".security[0].bearerAuth").isArray())
                .andExpect(jsonPath(read + ".summary").value("알림 한 건 읽음 처리"))
                .andExpect(jsonPath(read + ".security[0].bearerAuth").isArray());
    }

    @Test
    void listsAndMarksOnlyRecentNotificationsOwnedByTheSignedInUser() throws Exception {
        UUID owner = member("ACTIVE");
        UUID first = member("ACTIVE");
        UUID second = member("ACTIVE");
        long surveyId = survey(owner, 3, 5);
        reserve(surveyId, 15, 0);
        jdbcTemplate.update("UPDATE users SET notification_enabled = false, role = 'ADMIN' WHERE user_id = ?", owner);

        submit(surveyId, startSlot(surveyId, first), first).andExpect(status().isOk());
        submit(surveyId, startSlot(surveyId, second), second).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM notification WHERE survey_id = ? AND created_at = updated_at
                """, Long.class, surveyId)).isEqualTo(2L);
        jdbcTemplate.update("UPDATE notification SET created_at = now() WHERE survey_id = ?", surveyId);
        List<Long> ids = jdbcTemplate.queryForList("SELECT id FROM notification WHERE survey_id = ? ORDER BY id DESC",
                Long.class, surveyId);
        assertThat(ids).hasSize(2);
        long newest = ids.get(0);
        long older = ids.get(1);

        String ownerAuth = "Bearer " + jwtProvider.issueAccessToken(owner).value();
        String firstAuth = "Bearer " + jwtProvider.issueAccessToken(first).value();
        String unread = NOTIFICATIONS + "/unread";
        String read = NOTIFICATIONS + "/{notificationId}/read";
        mvc.perform(get(NOTIFICATIONS)).andExpect(status().isUnauthorized());
        mvc.perform(get(unread)).andExpect(status().isUnauthorized());
        mvc.perform(patch(read, newest)).andExpect(status().isUnauthorized());

        mvc.perform(get(NOTIFICATIONS).header(HttpHeaders.AUTHORIZATION, ownerAuth).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.content[0].notificationId").value(newest))
                .andExpect(jsonPath("$.data.content[0].surveyId").value(surveyId))
                .andExpect(jsonPath("$.data.content[0].surveyTitle").value("업무 도구 조사"))
                .andExpect(jsonPath("$.data.content[0].type").value("NEW_SURVEY_RESPONSE"))
                .andExpect(jsonPath("$.data.content[0].readAt").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.data.pageInfo.nextCursor").value(Long.toString(newest)));
        mvc.perform(get(NOTIFICATIONS).header(HttpHeaders.AUTHORIZATION, ownerAuth)
                        .param("cursor", Long.toString(newest)).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].notificationId").value(older))
                .andExpect(jsonPath("$.data.pageInfo.hasNext").value(false));
        mvc.perform(get(NOTIFICATIONS).header(HttpHeaders.AUTHORIZATION, ownerAuth).param("size", "51"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(NOTIFICATIONS).header(HttpHeaders.AUTHORIZATION, firstAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content").isEmpty());
        mvc.perform(get(unread).header(HttpHeaders.AUTHORIZATION, ownerAuth)).andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.data.hasUnread").value(true));
        mvc.perform(patch(read, newest).header(HttpHeaders.AUTHORIZATION, firstAuth))
                .andExpect(status().isNotFound());

        mvc.perform(patch(read, newest).header(HttpHeaders.AUTHORIZATION, ownerAuth)).andExpect(status().isOk());
        OffsetDateTime readAt = jdbcTemplate.queryForObject("SELECT read_at FROM notification WHERE id = ?",
                OffsetDateTime.class, newest);
        assertThat(readAt).isNotNull();
        mvc.perform(patch(read, newest).header(HttpHeaders.AUTHORIZATION, ownerAuth)).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("SELECT read_at FROM notification WHERE id = ?",
                OffsetDateTime.class, newest)).isEqualTo(readAt);
        assertThat(jdbcTemplate.queryForObject("SELECT updated_at FROM notification WHERE id = ?",
                OffsetDateTime.class, newest)).isEqualTo(readAt);

        jdbcTemplate.update("UPDATE notification SET created_at = now() - interval '31 days' WHERE id = ?", older);
        mvc.perform(get(unread).header(HttpHeaders.AUTHORIZATION, ownerAuth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasUnread").value(false));
        mvc.perform(get(NOTIFICATIONS).header(HttpHeaders.AUTHORIZATION, ownerAuth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1));
        mvc.perform(patch(read, older).header(HttpHeaders.AUTHORIZATION, ownerAuth)).andExpect(status().isNotFound());
        notificationCleanupScheduler.deleteExpiredNotifications();
        assertThat(jdbcTemplate.queryForList("SELECT id FROM notification WHERE survey_id = ?", Long.class, surveyId))
                .containsExactly(newest);
    }

    @Test
    void seedReclaimNotifiesOnlyTheRespondentAndCanBeCanceledWithOperatorFunds() throws Exception {
        UUID admin = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id = ?", admin);
        long surveyId = jdbcTemplate.queryForObject("""
                INSERT INTO survey (user_id, registered_by, survey_type, title, external_url, status, target_count,
                    duration_minutes, pay_minutes, target_description, created_at, updated_at)
                SELECT user_id, ?, 'CIRCULATION_SEED', '시드 설문', 'https://example.com/form', 'OPEN',
                    1, 5, 5, '참여자', now(), now()
                FROM users WHERE is_bonus_issuer RETURNING id
                """, Long.class, admin);
        surveys.add(surveyId);
        reserve(surveyId, 5, 0);

        long responseId = startSlot(surveyId, respondent);
        submit(surveyId, responseId, respondent).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM notification WHERE survey_id = ?",
                Long.class, surveyId)).isZero();

        String reclaim = "/api/v1/admin/seed-surveys/{surveyId}/responses/{responseId}/reclaim";
        String access = jwtProvider.issueAccessToken(admin).value();
        String request = """
                {"reason":"운영진 회수 설명"}
                """;
        MvcResult decision = mvc.perform(post(reclaim, surveyId, responseId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)
                .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andReturn();
        mvc.perform(post(reclaim, surveyId, responseId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + access)
                .contentType(MediaType.APPLICATION_JSON).content(request))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("RESPONSE_ALREADY_REPORTED"));
        long reportId = JsonPath.<Number>read(decision.getResponse().getContentAsString(), "$.data.reportId").longValue();
        assertThat(jdbcTemplate.queryForList("SELECT recipient_id FROM notification WHERE survey_id = ?",
                UUID.class, surveyId)).containsExactly(respondent);
        MvcResult inbox = notifications(respondent).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[*].type").value(Matchers.contains("RESPONSE_RECLAIMED")))
                .andExpect(jsonPath("$.data.content[0].reportId").value(reportId))
                .andReturn();
        long linkedReportId = JsonPath.<Number>read(inbox.getResponse().getContentAsString(),
                "$.data.content[0].reportId").longValue();
        respondentReportDetail(linkedReportId, respondent).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.reclaimedMinutes").value(5))
                .andExpect(jsonPath("$.data.explanation").value("운영진 회수 설명"));

        cancelReport(reportId, admin, CANCEL_FROM_REPORTER).andExpect(status().isBadRequest());
        cancelReport(reportId, admin, CANCEL_FROM_OPERATOR).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"))
                .andExpect(jsonPath("$.data.processing.reporterDebitedMinutes").value(0));
        respondentReportDetail(linkedReportId, respondent).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"))
                .andExpect(jsonPath("$.data.reclaimedMinutes").value(5))
                .andExpect(jsonPath("$.data.explanation").value("운영진 회수 설명"));
        assertThat(jdbcTemplate.queryForList("SELECT recipient_id FROM notification WHERE survey_id = ?",
                UUID.class, surveyId)).containsExactly(respondent);
    }

    @Test
    void rollsBackTheNotificationWithAnAcceptedSubmission() throws Exception {
        UUID owner = member("ACTIVE");
        UUID respondent = member("ACTIVE");
        long surveyId = survey(owner, 1, 5);
        reserve(surveyId, 5, 0);
        long slot = startSlot(surveyId, respondent);

        transactionTemplate.executeWithoutResult(transaction -> {
            var result = surveyService.submit(respondent, surveyId, slot,
                    new SurveySubmitRequest(OBJECT_KEY, PerceivedDuration.ABOUT_THE_SAME));
            assertThat(result.status()).isEqualTo(SurveyResponseStatus.CONFIRMED);
            assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM notification WHERE survey_id = ?",
                    Long.class, surveyId)).isEqualTo(2L);
            transaction.setRollbackOnly();
        });

        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM notification WHERE survey_id = ?",
                Long.class, surveyId)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM survey_response WHERE id = ?",
                String.class, slot)).isEqualTo("IN_PROGRESS");
    }

    @Test
    void rejectsInvalidImagesAndRollsBackAConfirmationWhenTheReserveCannotPay() throws Exception {
        UUID author = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(author, 1, 5);
        reserve(surveyId, 1, 3);
        long slot = startSlot(surveyId, participant);

        mvc.perform(post(SUBMIT, surveyId, slot)).andExpect(status().isUnauthorized());
        submit(surveyId, slot, author).andExpect(status().isNotFound());
        mvc.perform(post(SUBMIT, surveyId, slot)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(participant).value())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"objectKey":"screenshot-key"}
                        """)).andExpect(status().isBadRequest());
        verifyNoInteractions(screenshotStorage);
        doThrow(new ApiException(ErrorCode.INVALID_SCREENSHOT)).doNothing().when(screenshotStorage)
                .validateUploadedObject(surveyId, slot, OBJECT_KEY);
        submit(surveyId, slot, participant).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_SCREENSHOT"));
        submit(surveyId, slot, participant).andExpect(status().isInternalServerError());

        assertThat(transferCount(surveyId)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM notification WHERE survey_id = ?",
                Long.class, surveyId)).isZero();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT status FROM survey_response WHERE id = ? AND submitted_at IS NULL AND screenshot_key IS NULL
                """, String.class, slot)).isEqualTo("IN_PROGRESS");
        assertThat(jdbcTemplate.queryForObject("""
                SELECT balance + bonus_balance FROM time_account WHERE survey_id = ?
                """, Integer.class, surveyId)).isEqualTo(4);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM time_account WHERE user_id = ?
                """, Long.class, participant)).isZero();
    }

    @Test
    void acceptsALateSubmissionWithSpaceAndReleasesTheSameUsersNewerSlot() throws Exception {
        long surveyId = survey(member("ACTIVE"), 2, 5);
        reserve(surveyId, 10, 0);
        UUID participant = member("ACTIVE");
        long oldSlot = startSlot(surveyId, participant);
        expire(oldSlot);
        long newSlot = startSlot(surveyId, participant);

        submit(surveyId, oldSlot, participant).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        submit(surveyId, newSlot, participant).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ALREADY_RESPONDED"));
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM survey_response WHERE id = ?", String.class, newSlot))
                .isEqualTo("EXPIRED");
        assertThat(transferCount(surveyId)).isEqualTo(1);
    }

    @Test
    void recordsAnUnpaidRejectionWhenALateSlotHasBeenTaken() throws Exception {
        long surveyId = survey(member("ACTIVE"), 1, 5);
        UUID late = member("ACTIVE");
        long expiredSlot = startSlot(surveyId, late);
        expire(expiredSlot);
        startSlot(surveyId, member("ACTIVE"));

        for (int attempt = 0; attempt < 2; attempt++) {
            submit(surveyId, expiredSlot, late).andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("REJECTED"))
                    .andExpect(jsonPath("$.data.paidMinutes").value(0))
                    .andExpect(jsonPath("$.data.confirmedResponseCount").value(0))
                    .andExpect(jsonPath("$.data.rejectionReason").value("SLOT_UNAVAILABLE"));
        }
        verify(screenshotStorage, times(1)).validateUploadedObject(surveyId, expiredSlot, OBJECT_KEY);
        assertThat(transferCount(surveyId)).isZero();
    }

    @Test
    void aLateParticipantCanFinishSubmittingAfterAnotherParticipantReachesTheGoal() throws Exception {
        long surveyId = survey(member("ACTIVE"), 1, 5);
        reserve(surveyId, 5, 0);
        UUID late = member("ACTIVE");
        UUID winner = member("ACTIVE");
        long expiredSlot = startSlot(surveyId, late);
        expire(expiredSlot);
        long winningSlot = startSlot(surveyId, winner);
        submit(surveyId, winningSlot, winner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        when(screenshotStorage.presignUpload(surveyId, expiredSlot, "image/png")).thenReturn(
                new SurveyScreenshotUploadResponse("https://example.com/upload", OBJECT_KEY,
                        Map.of("if-none-match", "*"), Instant.now().plusSeconds(300)));

        upload(surveyId, expiredSlot, late, "image/png", 500).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.objectKey").value(OBJECT_KEY));
        submit(surveyId, expiredSlot, late).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        assertThat(transferCount(surveyId)).isEqualTo(1);
    }

    @Test
    void withdrawalClosesOwnedSurveysAndReleasesOnlyTheMembersSlots() throws Exception {
        UUID withdrawing = member("ACTIVE");
        createOwnerAccount(withdrawing);
        long ownedSurvey = survey(withdrawing, 3, 5);
        reserve(ownedSurvey, 15, 0);
        UUID participant = member("ACTIVE");
        long keptSlot = startSlot(ownedSurvey, participant);
        long expiringSlot = startSlot(ownedSurvey, member("ACTIVE"));
        OffsetDateTime keptDeadline = expiresAt(keptSlot);

        UUID otherOwner = member("ACTIVE");
        createOwnerAccount(otherOwner);
        long openSurvey = survey(otherOwner, 1, 5);
        long releasedOpenSlot = startSlot(openSurvey, withdrawing);
        long closedSurvey = survey(otherOwner, 2, 5);
        reserve(closedSurvey, 10, 0);
        long otherSlot = startSlot(closedSurvey, member("ACTIVE"));
        UUID respondent = member("ACTIVE");
        long releasedClosedSlot = startSlot(closedSurvey, withdrawing);
        close(closedSurvey, otherOwner).andExpect(status().isOk());
        long completedSurvey = survey(otherOwner, 1, 5);
        reserve(completedSurvey, 5, 0);
        long confirmedSlot = startSlot(completedSurvey, withdrawing);
        submit(completedSurvey, confirmedSlot, withdrawing).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        submitReport(completedSurvey, confirmedSlot, otherOwner, REPORT_BODY).andExpect(status().isCreated());

        withdrawalService.withdraw(withdrawing);
        withdrawalService.withdraw(withdrawing);

        assertThat(jdbcTemplate.queryForObject("SELECT status FROM survey WHERE id = ?", String.class, ownedSurvey))
                .isEqualTo("CLOSED");
        assertThat(expiresAt(keptSlot)).isEqualTo(keptDeadline);
        start(ownedSurvey, respondent).andExpect(status().isConflict());
        submit(ownedSurvey, keptSlot, participant).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        expire(expiringSlot);
        closeRefundScheduler.settleExpiredSlots();
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?",
                Integer.class, withdrawing)).isEqualTo(15);
        assertThat(jdbcTemplate.queryForList("""
                SELECT status FROM survey_response WHERE id IN (?, ?)
                """, String.class, releasedOpenSlot, releasedClosedSlot)).containsExactly("EXPIRED", "EXPIRED");
        start(openSurvey, respondent).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForList("""
                SELECT response_id FROM time_transfer WHERE survey_id = ? AND type = 'SURVEY_SLOT_EXPIRED_REFUND'
                """, Long.class, closedSurvey)).containsExactly(releasedClosedSlot);
        assertThat(jdbcTemplate.queryForObject("SELECT close_refund_pending FROM survey_response WHERE id = ?",
                Boolean.class, otherSlot)).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM survey_response WHERE id = ?",
                String.class, confirmedSlot)).isEqualTo("CONFIRMED");
        when(screenshotStorage.presignView(any(), eq(Duration.ofMinutes(5))))
                .thenReturn(new SignedRead("https://example.com/evidence", Instant.now().plusSeconds(300)));
        reportDetail(completedSurvey, confirmedSlot, otherOwner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("탈퇴한 사용자"));
        UUID admin = member("ACTIVE");
        jdbcTemplate.update("UPDATE users SET role = 'ADMIN' WHERE user_id = ?", admin);
        mvc.perform(get(ADMIN_REPORTS)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(admin).value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].surveyId").value(completedSurvey))
                .andExpect(jsonPath("$.data.content[0].respondentNickname").value("탈퇴한 사용자"))
                .andExpect(jsonPath("$.data.counts.all").value(1));
    }

    @Test
    void concurrentWithdrawalAndSubmissionEitherRefundsOrPaysTheSlotOnce() throws Exception {
        UUID owner = member("ACTIVE");
        UUID withdrawing = member("ACTIVE");
        createOwnerAccount(owner);
        long surveyId = survey(owner, 1, 5);
        reserve(surveyId, 5, 0);
        long slot = startSlot(surveyId, withdrawing);
        close(surveyId, owner).andExpect(status().isOk());

        List<MvcResult> results = runTogether(() -> submit(surveyId, slot, withdrawing).andReturn(), () -> {
            withdrawalService.withdraw(withdrawing);
            return start(surveyId, withdrawing).andExpect(status().isForbidden()).andReturn();
        });

        int submitStatus = results.getFirst().getResponse().getStatus();
        assertThat(submitStatus).isIn(200, 403);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM survey_response WHERE id = ?",
                String.class, slot)).isEqualTo(submitStatus == 200 ? "CONFIRMED" : "EXPIRED");
        assertThat(jdbcTemplate.queryForList("SELECT type FROM time_transfer WHERE response_id = ?",
                String.class, slot))
                .containsExactly(submitStatus == 200 ? "SURVEY_RESPONSE_CONFIRMED" : "SURVEY_SLOT_EXPIRED_REFUND");
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE survey_id = ?",
                Integer.class, surveyId)).isZero();
    }

    @Test
    void closesOnlyTheOwnersSurveyAndSettlesEachHeldSlotOnce() throws Exception {
        UUID owner = member("ACTIVE");
        UUID accepted = member("ACTIVE");
        UUID valid = member("ACTIVE");
        UUID late = member("ACTIVE");
        UUID noSubmission = member("ACTIVE");
        long surveyId = survey(owner, 6, 5);
        reserve(surveyId, 30, 0);
        createOwnerAccount(owner);
        submit(surveyId, startSlot(surveyId, accepted), accepted).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        long validSlot = startSlot(surveyId, valid);
        long lateSlot = startSlot(surveyId, late);
        long silentSlot = startSlot(surveyId, noSubmission);
        long alreadyExpired = startSlot(surveyId, member("ACTIVE"));
        expire(alreadyExpired);

        mvc.perform(post(CLOSE, surveyId)).andExpect(status().isUnauthorized());
        close(surveyId, accepted).andExpect(status().isNotFound());
        close(surveyId, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.closedAt").isString())
                .andExpect(jsonPath("$.data.returnedMinutes").value(10))
                .andExpect(jsonPath("$.data.retainedMinutes").value(15));
        close(surveyId, owner).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("SURVEY_CLOSED"));
        start(surveyId, member("ACTIVE")).andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject("""
                SELECT balance FROM time_account WHERE user_id = ?
                """, Integer.class, owner)).isEqualTo(10);
        closeRefundScheduler.settleExpiredSlots();
        assertThat(transferCount(surveyId)).isEqualTo(2);

        submit(surveyId, validSlot, valid).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        expire(lateSlot);
        expire(silentSlot);
        submit(surveyId, lateSlot, late).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(closeRefundScheduler::settleExpiredSlots);
            var second = executor.submit(closeRefundScheduler::settleExpiredSlots);
            first.get(10, TimeUnit.SECONDS);
            second.get(10, TimeUnit.SECONDS);
        }
        closeRefundScheduler.settleExpiredSlots();

        assertThat(jdbcTemplate.queryForList("""
                SELECT response_id FROM time_transfer WHERE survey_id = ? AND type = 'SURVEY_SLOT_EXPIRED_REFUND'
                ORDER BY response_id
                """, Long.class, surveyId)).containsExactly(lateSlot, silentSlot);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?",
                Integer.class, owner)).isEqualTo(20);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE survey_id = ?",
                Integer.class, surveyId)).isZero();
        assertThat(jdbcTemplate.queryForObject("""
                SELECT count(*) FROM survey_response WHERE survey_id = ? AND close_refund_pending
                """, Long.class, surveyId)).isZero();
        mvc.perform(get("/api/v1/users/me/help-time")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(owner).value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].reason", Matchers.containsInAnyOrder(
                        "SURVEY_CLOSE_REFUND", "SURVEY_SLOT_EXPIRED_REFUND", "SURVEY_SLOT_EXPIRED_REFUND")));
    }

    @Test
    void increasesAnOpenSurveyOnceAndRecordsTheCharge() throws Exception {
        UUID owner = member("ACTIVE");
        UUID other = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);
        jdbcTemplate.update("UPDATE survey SET initial_target_count = 2 WHERE id = ?", surveyId);
        reserve(surveyId, 10, 0);
        createOwnerAccount(owner);
        jdbcTemplate.update("UPDATE time_account SET balance = 20 WHERE user_id = ?", owner);

        quoteTarget(surveyId, other, 2).andExpect(status().isNotFound());
        increaseTarget(surveyId, other, 2, SurveyStatus.OPEN, 2, 10).andExpect(status().isNotFound());
        quoteTarget(surveyId, owner, 0).andExpect(status().isBadRequest());
        quoteTarget(surveyId, owner, Integer.MAX_VALUE).andExpect(status().isBadRequest());
        increaseTarget(surveyId, owner, 0, SurveyStatus.OPEN, 2, 0).andExpect(status().isBadRequest());
        increaseTarget(surveyId, owner, Integer.MAX_VALUE, SurveyStatus.OPEN, 2, 0).andExpect(status().isBadRequest());
        quoteTarget(surveyId, owner, 2).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentStatus").value("OPEN"))
                .andExpect(jsonPath("$.data.currentTargetCount").value(2))
                .andExpect(jsonPath("$.data.targetCount").value(4))
                .andExpect(jsonPath("$.data.requiredMinutes").value(10))
                .andExpect(jsonPath("$.data.availableMinutes").value(20))
                .andExpect(jsonPath("$.data.shortageMinutes").value(0));
        increaseTarget(surveyId, owner, 2, SurveyStatus.OPEN, 2, 10).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.recruitment.targetCount").value(4))
                .andExpect(jsonPath("$.data.chargedMinutes").value(10))
                .andExpect(jsonPath("$.data.balanceAfter").value(10));
        increaseTarget(surveyId, owner, 2, SurveyStatus.OPEN, 2, 10).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("SURVEY_RECRUITMENT_CHANGED"));
        assertThat(jdbcTemplate.queryForMap("SELECT target_count, initial_target_count FROM survey WHERE id = ?", surveyId))
                .containsEntry("target_count", 4).containsEntry("initial_target_count", 2);
        assertThat(transferCount(surveyId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE survey_id = ?",
                Integer.class, surveyId)).isEqualTo(20);
        mvc.perform(get("/api/v1/users/me/help-time").param("filter", "SPENT")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(owner).value()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].reason").value("SURVEY_TARGET_INCREASED"))
                .andExpect(jsonPath("$.data.items[0].changeMinutes").value(-10));
    }

    @Test
    void reopensAGoalReachedSurveyForOnlyTheNewSeats() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(owner, 1, 5);
        reserve(surveyId, 5, 0);
        createOwnerAccount(owner);
        jdbcTemplate.update("UPDATE time_account SET balance = 10 WHERE user_id = ?", owner);
        submit(surveyId, startSlot(surveyId, participant), participant).andExpect(status().isOk());

        quoteTarget(surveyId, owner, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentStatus").value("GOAL_REACHED"))
                .andExpect(jsonPath("$.data.currentTargetCount").value(1))
                .andExpect(jsonPath("$.data.requiredMinutes").value(5));
        increaseTarget(surveyId, owner, 1, SurveyStatus.GOAL_REACHED, 1, 5).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recruitment.confirmedCount").value(1))
                .andExpect(jsonPath("$.data.recruitment.remainingCount").value(1));
        assertThat(jdbcTemplate.queryForMap("SELECT status, closed_at FROM survey WHERE id = ?", surveyId))
                .containsEntry("status", "OPEN").containsEntry("closed_at", null);
        UUID secondParticipant = member("ACTIVE");
        long secondSlot = startSlot(surveyId, secondParticipant);
        submit(surveyId, secondSlot, secondParticipant).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForList("""
                SELECT type FROM notification WHERE survey_id = ? ORDER BY id
                """, String.class, surveyId))
                .containsExactly("NEW_SURVEY_RESPONSE", "SURVEY_GOAL_REACHED",
                        "NEW_SURVEY_RESPONSE", "SURVEY_GOAL_REACHED");
    }

    @Test
    void appliesOpenSurveyCertificationRulesAfterReopeningAndRejectsOutdatedQuotes() throws Exception {
        UUID owner = member("ACTIVE");
        UUID expired = member("ACTIVE");
        UUID active = member("ACTIVE");
        UUID paid = member("ACTIVE");
        UUID rejected = member("ACTIVE");
        long surveyId = survey(owner, 4, 5);
        reserve(surveyId, 20, 0);
        createOwnerAccount(owner);
        jdbcTemplate.update("UPDATE time_account SET balance = 15 WHERE user_id = ?", owner);
        submit(surveyId, startSlot(surveyId, paid), paid).andExpect(status().isOk());
        long expiredSlot = startSlot(surveyId, expired);
        long activeSlot = startSlot(surveyId, active);
        long rejectedSlot = startSlot(surveyId, rejected);
        expire(rejectedSlot);

        close(surveyId, owner).andExpect(status().isOk());
        submit(surveyId, rejectedSlot, rejected).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM notification WHERE survey_id = ?",
                Long.class, surveyId)).isEqualTo(1L);
        increaseTarget(surveyId, owner, 1, SurveyStatus.OPEN, 4, 10).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("SURVEY_RECRUITMENT_CHANGED"));
        quoteTarget(surveyId, owner, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.currentStatus").value("CLOSED"))
                .andExpect(jsonPath("$.data.currentTargetCount").value(4))
                .andExpect(jsonPath("$.data.requiredMinutes").value(10));
        expire(expiredSlot);
        increaseTarget(surveyId, owner, 1, SurveyStatus.CLOSED, 4, 10).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("SURVEY_RECRUITMENT_CHANGED"));
        assertThat(transferCount(surveyId)).isEqualTo(2);

        quoteTarget(surveyId, owner, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requiredMinutes").value(15))
                .andExpect(jsonPath("$.data.availableMinutes").value(25));
        increaseTarget(surveyId, owner, 1, SurveyStatus.CLOSED, 4, 15).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recruitment.inProgressCount").value(1))
                .andExpect(jsonPath("$.data.recruitment.remainingCount").value(3))
                .andExpect(jsonPath("$.data.chargedMinutes").value(15))
                .andExpect(jsonPath("$.data.balanceAfter").value(10));
        assertThat(transferCount(surveyId)).isEqualTo(4);
        assertThat(jdbcTemplate.queryForList("""
                SELECT response_id FROM time_transfer WHERE survey_id = ? AND type = 'SURVEY_SLOT_EXPIRED_REFUND'
                """, Long.class, surveyId)).containsExactly(expiredSlot);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE survey_id = ?",
                Integer.class, surveyId)).isEqualTo(20);
        submit(surveyId, expiredSlot, expired).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.paidMinutes").value(5));
        submit(surveyId, rejectedSlot, rejected).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        start(surveyId, active).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.responseId").value(activeSlot));
        expire(activeSlot);
        closeRefundScheduler.settleExpiredSlots();
        assertThat(transferCount(surveyId)).isEqualTo(5);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE survey_id = ?",
                Integer.class, surveyId)).isEqualTo(15);
    }

    @Test
    void leavesTheSurveyClosedAndRollsBackExpiredRefundsWhenTheOwnerCannotIncrease() throws Exception {
        UUID owner = member("ACTIVE");
        long surveyId = survey(owner, 1, 5);
        reserve(surveyId, 5, 0);
        createOwnerAccount(owner);
        long slot = startSlot(surveyId, member("ACTIVE"));
        close(surveyId, owner).andExpect(status().isOk());
        expire(slot);

        quoteTarget(surveyId, owner, 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requiredMinutes").value(10))
                .andExpect(jsonPath("$.data.availableMinutes").value(5))
                .andExpect(jsonPath("$.data.shortageMinutes").value(5));
        increaseTarget(surveyId, owner, 1, SurveyStatus.CLOSED, 1, 10).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INSUFFICIENT_HELP_TIME"))
                .andExpect(jsonPath("$.error.message").value("5분이 모자라요. 추가할 인원을 줄이거나 도움 시간을 더 모아주세요."));
        assertThat(jdbcTemplate.queryForMap("SELECT status, target_count FROM survey WHERE id = ?", surveyId))
                .containsEntry("status", "CLOSED").containsEntry("target_count", 1);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE user_id = ?",
                Integer.class, owner)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT close_refund_pending FROM survey_response WHERE id = ?",
                Boolean.class, slot)).isTrue();
        assertThat(transferCount(surveyId)).isZero();
    }

    @Test
    void closesAndPaysAnInTimeSubmissionWhenBothRequestsRunTogether() throws Exception {
        UUID owner = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);
        createOwnerAccount(owner);
        reserve(surveyId, 10, 0);
        long slot = startSlot(surveyId, participant);

        runTogether(
                () -> close(surveyId, owner).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.returnedMinutes").value(5)).andReturn(),
                () -> submit(surveyId, slot, participant).andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.status").value("CONFIRMED")).andReturn());

        assertThat(transferCount(surveyId)).isEqualTo(2);
        assertThat(jdbcTemplate.queryForObject("SELECT balance FROM time_account WHERE survey_id = ?",
                Integer.class, surveyId)).isZero();
        assertThat(jdbcTemplate.queryForObject("SELECT close_refund_pending FROM survey_response WHERE id = ?",
                Boolean.class, slot)).isFalse();
    }

    @Test
    void restoresValidBonusAndReclaimsExpiredBonusWithoutCreditingTheOwner() throws Exception {
        UUID owner = member("ACTIVE");
        long surveyId = survey(owner, 1, 5);
        createOwnerAccount(owner);
        reserve(surveyId, 2, 3);
        jdbcTemplate.update("""
                INSERT INTO signup_bonus (user_id, granted_minutes, granted_at, expires_at, created_at, updated_at)
                VALUES (?, 15, now() - interval '1 day', now() + interval '29 days', now(), now())
                """, owner);

        close(surveyId, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.returnedMinutes").value(5));
        assertThat(jdbcTemplate.queryForMap("SELECT balance, bonus_balance FROM time_account WHERE user_id = ?", owner))
                .containsEntry("balance", 2L).containsEntry("bonus_balance", 3);

        long secondSurvey = survey(owner, 1, 5);
        reserve(secondSurvey, 3, 2);
        long held = startSlot(secondSurvey, member("ACTIVE"));
        close(secondSurvey, owner).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.returnedMinutes").value(0))
                .andExpect(jsonPath("$.data.retainedMinutes").value(5));
        jdbcTemplate.update("""
                UPDATE signup_bonus SET expires_at = now() - interval '1 second' WHERE user_id = ?
                """, owner);
        expire(held);
        closeRefundScheduler.settleExpiredSlots();

        assertThat(jdbcTemplate.queryForMap("SELECT balance, bonus_balance FROM time_account WHERE user_id = ?", owner))
                .containsEntry("balance", 5L).containsEntry("bonus_balance", 3);
        assertThat(jdbcTemplate.queryForList("""
                SELECT a.owner_type, t.amount, t.bonus_amount
                FROM time_transaction t JOIN time_transfer f ON f.id = t.time_transfer_id
                JOIN time_account a ON a.id = t.time_account_id
                WHERE f.response_id = ? ORDER BY a.owner_type
                """, held)).containsExactly(
                Map.of("owner_type", "BONUS_ISSUER", "amount", 2, "bonus_amount", 0),
                Map.of("owner_type", "SURVEY", "amount", -3, "bonus_amount", -2),
                Map.of("owner_type", "USER", "amount", 3, "bonus_amount", 0));
    }

    @Test
    void locksExpiredRefundAccountsInTheSameOrderAsASeedReclaim() throws Exception {
        UUID owner = member("ACTIVE");
        long surveyId = survey(owner, 1, 5);
        createOwnerAccount(owner);
        reserve(surveyId, 3, 2);

        try (var reclaimConnection = jdbcTemplate.getDataSource().getConnection();
                var executor = Executors.newSingleThreadExecutor()) {
            reclaimConnection.setAutoCommit(false);
            try (var statement = reclaimConnection.createStatement();
                    var issuer = statement.executeQuery("""
                            SELECT id, pg_backend_pid() FROM time_account
                            WHERE owner_type = 'BONUS_ISSUER' FOR UPDATE
                            """)) {
                assertThat(issuer.next()).isTrue();
                int reclaimPid = issuer.getInt(2);

                var closing = executor.submit(() -> close(surveyId, owner)
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.data.returnedMinutes").value(3)));
                try {
                    boolean closeIsWaiting = false;
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                    while (!closeIsWaiting && System.nanoTime() < deadline) {
                        closeIsWaiting = Boolean.TRUE.equals(jdbcTemplate.queryForObject("""
                                SELECT EXISTS (
                                    SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))
                                )
                                """, Boolean.class, reclaimPid));
                        if (!closeIsWaiting) {
                            Thread.sleep(20);
                        }
                    }
                    assertThat(closeIsWaiting).isTrue();

                    // A seed reclaim locks the issuer first, then the respondent. The refund must still be
                    // waiting on the issuer without holding this respondent's account.
                    try (var ownerLock = reclaimConnection.prepareStatement(
                            "SELECT id FROM time_account WHERE user_id = ? FOR UPDATE NOWAIT")) {
                        ownerLock.setObject(1, owner);
                        try (var account = ownerLock.executeQuery()) {
                            assertThat(account.next()).isTrue();
                            assertThat(account.getLong(1)).isGreaterThan(issuer.getLong(1));
                        }
                    }
                } finally {
                    reclaimConnection.rollback();
                }
                closing.get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void rollsBackClosureAndPendingSlotsWhenTheRefundCannotBePaid() throws Exception {
        UUID owner = member("ACTIVE");
        long surveyId = survey(owner, 2, 5);
        reserve(surveyId, 4, 0);
        long slot = startSlot(surveyId, member("ACTIVE"));

        close(surveyId, owner).andExpect(status().isInternalServerError());
        assertThat(jdbcTemplate.queryForMap("SELECT status, closed_at FROM survey WHERE id = ?", surveyId))
                .containsEntry("status", "OPEN").containsEntry("closed_at", null);
        assertThat(jdbcTemplate.queryForObject("SELECT close_refund_pending FROM survey_response WHERE id = ?",
                Boolean.class, slot)).isFalse();
        assertThat(transferCount(surveyId)).isZero();
    }

    @Test
    void onlySlotsStillValidAfterEarlyClosureArePaid() throws Exception {
        long surveyId = survey(member("ACTIVE"), 2, 5);
        reserve(surveyId, 5, 0);
        UUID activeParticipant = member("ACTIVE");
        UUID expiredParticipant = member("ACTIVE");
        long validSlot = startSlot(surveyId, activeParticipant);
        long expiredSlot = startSlot(surveyId, expiredParticipant);
        jdbcTemplate.update("UPDATE survey SET status = 'CLOSED', closed_at = now() WHERE id = ?", surveyId);
        expire(expiredSlot);

        submit(surveyId, validSlot, activeParticipant).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
        submit(surveyId, expiredSlot, expiredParticipant).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REJECTED"));
        assertThat(transferCount(surveyId)).isEqualTo(1);
    }

    @Test
    void countsKoreanDayEarningsAndActiveSlotsButLetsTheLastSurveyPayInFull() throws Exception {
        UUID author = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long priorSurvey = survey(author, 1, 10);
        long surveyId = survey(author, 1, 30);
        long nextSurvey = survey(author, 1, 5);
        reserve(surveyId, 30, 0);
        jdbcTemplate.update("UPDATE survey SET pay_minutes = 30 WHERE id = ?", surveyId);
        long priorSlot = startSlot(priorSurvey, participant);
        ZoneId zone = ZoneId.of("Asia/Seoul");
        OffsetDateTime midnight = LocalDate.now(zone).atStartOfDay(zone).toOffsetDateTime();
        jdbcTemplate.update("""
                UPDATE survey_response SET status = 'CONFIRMED', submitted_at = ?, paid_minutes = 200 WHERE id = ?
                """, midnight.minusSeconds(1), priorSlot);
        long slot = startSlot(surveyId, participant);
        jdbcTemplate.update("UPDATE survey_response SET submitted_at = ?, paid_minutes = 190 WHERE id = ?",
                midnight, priorSlot);

        start(surveyId, participant).andExpect(status().isOk()).andExpect(jsonPath("$.data.responseId").value(slot));
        assertDailyLimit(nextSurvey, participant);
        submit(surveyId, slot, participant).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.paidMinutes").value(30))
                .andExpect(jsonPath("$.data.confirmedResponseCount").value(2));
        assertDailyLimit(nextSurvey, participant);
        assertThat(slotCount(nextSurvey)).isZero();

        jdbcTemplate.update("UPDATE survey_response SET paid_minutes = 170 WHERE id = ?", priorSlot);
        assertDailyLimit(nextSurvey, participant);
        jdbcTemplate.update("UPDATE survey_response SET paid_minutes = 169 WHERE id = ?", priorSlot);
        start(nextSurvey, participant).andExpect(status().isOk());
    }

    @Test
    void concurrentStartsForDifferentSurveysCannotBothUseTheSameRemainingAllowance() throws Exception {
        UUID author = member("ACTIVE");
        UUID participant = member("ACTIVE");
        long pending = survey(author, 1, 190);
        long first = survey(author, 1, 30);
        long second = survey(author, 1, 30);
        long pendingSlot = startSlot(pending, participant);

        List<MvcResult> results = runTogether(() -> start(first, participant).andReturn(),
                () -> start(second, participant).andReturn());

        assertThat(results).extracting(result -> result.getResponse().getStatus()).containsExactlyInAnyOrder(200, 409);
        assertThat(slotCount(first) + slotCount(second)).isEqualTo(1);
        expire(pendingSlot);
        start(slotCount(first) == 0 ? first : second, participant).andExpect(status().isOk());
    }

    private void assertDailyLimit(long surveyId, UUID userId) throws Exception {
        start(surveyId, userId).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DAILY_HELP_TIME_LIMIT_REACHED"))
                .andExpect(jsonPath("$.data.externalUrl").doesNotExist());
    }

    private void reserve(long surveyId, int balance, int bonus) {
        jdbcTemplate.update("""
                INSERT INTO time_account (survey_id, owner_type, balance, bonus_balance, created_at, updated_at)
                VALUES (?, 'SURVEY', ?, ?, now(), now())
                """, surveyId, balance, bonus);
    }

    private void createOwnerAccount(UUID owner) {
        jdbcTemplate.update("""
                INSERT INTO time_account (user_id, owner_type, created_at, updated_at)
                VALUES (?, 'USER', now(), now())
                """, owner);
    }

    private long transferCount(long surveyId) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM time_transfer WHERE survey_id = ?", Long.class, surveyId);
    }

    private void expire(long slot) {
        jdbcTemplate.update("""
                UPDATE survey_response SET started_at = now() - interval '15 minutes', expires_at = now() WHERE id = ?
                """, slot);
    }

    private ResultActions submit(long surveyId, long slot, UUID userId) throws Exception {
        return mvc.perform(post(SUBMIT, surveyId, slot)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"objectKey":"%s", "perceivedDuration":"ABOUT_THE_SAME"}
                        """.formatted(OBJECT_KEY)));
    }

    private ResultActions reportUpload(long surveyId, long responseId, UUID userId) throws Exception {
        return mvc.perform(post(REPORT_UPLOAD, surveyId, responseId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"contentType":"image/png","sizeBytes":100}
                        """));
    }

    private ResultActions submitReport(long surveyId, long responseId, UUID userId, String body) throws Exception {
        return mvc.perform(post(REPORT, surveyId, responseId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions reportDetail(long surveyId, long responseId, UUID userId) throws Exception {
        return mvc.perform(get(REPORT, surveyId, responseId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value()));
    }

    private ResultActions respondentReportDetail(long reportId, UUID userId) throws Exception {
        return mvc.perform(get(RESPONDENT_REPORT, reportId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value()));
    }

    private ResultActions notifications(UUID userId) throws Exception {
        return mvc.perform(get(NOTIFICATIONS)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value()));
    }

    private long fileReport(UUID reporter, UUID respondent) throws Exception {
        return fileReport(reporter, respondent, 10, 0);
    }

    private long fileReport(UUID reporter, UUID respondent, int balance, int bonus) throws Exception {
        long surveyId = survey(reporter, 2, 5);
        reserve(surveyId, balance, bonus);
        long responseId = startSlot(surveyId, respondent);
        submit(surveyId, responseId, respondent).andExpect(status().isOk());
        MvcResult submitted = submitReport(surveyId, responseId, reporter, REPORT_BODY)
                .andExpect(status().isCreated()).andReturn();
        return JsonPath.<Number>read(submitted.getResponse().getContentAsString(), "$.data.reportId").longValue();
    }

    private ResultActions decideReport(long reportId, UUID userId, String body) throws Exception {
        return mvc.perform(post(ADMIN_REPORTS + "/{id}/decision", reportId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions cancelReport(long reportId, UUID userId, String body) throws Exception {
        return mvc.perform(post(CANCEL_REPORT, reportId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private long startSlot(long surveyId, UUID userId) throws Exception {
        return responseId(start(surveyId, userId).andExpect(status().isOk()).andReturn());
    }

    private ResultActions upload(long surveyId, long responseId, UUID userId, String contentType, long sizeBytes)
            throws Exception {
        return mvc.perform(post(UPLOAD, surveyId, responseId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"contentType":"%s", "sizeBytes":%d}
                        """.formatted(contentType, sizeBytes)));
    }

    private List<MvcResult> startTogether(long surveyId, UUID first, UUID second) throws Exception {
        return runTogether(() -> start(surveyId, first).andReturn(), () -> start(surveyId, second).andReturn());
    }

    private List<MvcResult> runTogether(Callable<MvcResult> first, Callable<MvcResult> second) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstRequest = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return first.call();
            });
            var secondRequest = executor.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                return second.call();
            });
            return List.of(firstRequest.get(10, TimeUnit.SECONDS), secondRequest.get(10, TimeUnit.SECONDS));
        }
    }

    private ResultActions start(long surveyId, UUID userId) throws Exception {
        String access = jwtProvider.issueAccessToken(userId).value();
        return mvc.perform(post(START, surveyId).header(HttpHeaders.AUTHORIZATION, "Bearer " + access));
    }

    private ResultActions close(long surveyId, UUID userId) throws Exception {
        return mvc.perform(post(CLOSE, surveyId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(userId).value()));
    }

    private ResultActions quoteTarget(long surveyId, UUID owner, int additionalCount) throws Exception {
        return mvc.perform(get(TARGET_INCREASES, surveyId).param("additionalCount", Integer.toString(additionalCount))
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(owner).value()));
    }

    private ResultActions increaseTarget(long surveyId, UUID owner, int additionalCount, SurveyStatus expectedStatus,
            int expectedTargetCount, int requiredMinutes) throws Exception {
        return mvc.perform(post(TARGET_INCREASES, surveyId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(owner).value())
                .contentType(MediaType.APPLICATION_JSON).content("""
                        {"additionalCount":%d,"expectedStatus":"%s","expectedTargetCount":%d,"expectedRequiredMinutes":%d}
                        """.formatted(additionalCount, expectedStatus.name(), expectedTargetCount, requiredMinutes)));
    }

    private ResultActions received(long surveyId, UUID owner) throws Exception {
        return mvc.perform(get(RECEIVED, surveyId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(owner).value()));
    }

    private ResultActions screenshot(long surveyId, long responseId, UUID owner) throws Exception {
        return mvc.perform(get(SCREENSHOT, surveyId, responseId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtProvider.issueAccessToken(owner).value()));
    }

    private static long responseId(MvcResult result) throws Exception {
        return JsonPath.<Number>read(result.getResponse().getContentAsString(), "$.data.responseId").longValue();
    }

    private OffsetDateTime expiresAt(long responseId) {
        return jdbcTemplate.queryForObject("SELECT expires_at FROM survey_response WHERE id = ?",
                OffsetDateTime.class, responseId);
    }

    private long slotCount(long surveyId) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM survey_response WHERE survey_id = ?",
                Long.class, surveyId);
    }

    private UUID member(String status) {
        UUID userId = UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO users (user_id, kakao_id, birth_date, role, status, created_at, updated_at)
                VALUES (?, ?, DATE '2000-01-01', 'USER', ?, now(), now())
                """, userId, userId.toString(), status);
        users.add(userId);
        if (status.equals("ACTIVE")) {
            jdbcTemplate.update("""
                    INSERT INTO user_profile (user_id, gender, job, region, created_at, updated_at)
                    VALUES (?, 'FEMALE', 'EMPLOYEE', 'SEOUL', now(), now())
                    """, userId);
        }
        return userId;
    }

    private long survey(UUID owner, int targetCount, int durationMinutes) {
        long surveyId = jdbcTemplate.queryForObject("""
                INSERT INTO survey (user_id, title, external_url, status, target_count, duration_minutes, pay_minutes,
                    target_description, created_at, updated_at)
                VALUES (?, '업무 도구 조사', 'https://example.com/form', 'OPEN', ?, ?, 5, '업무 도구를 사용해 본 분',
                    now(), now()) RETURNING id
                """, Long.class, owner, targetCount, durationMinutes);
        surveys.add(surveyId);
        return surveyId;
    }
}
