package com.formasiserver.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.auth.jwt.JwtProvider;
import com.formasiserver.domain.auth.oauth.KakaoClient;
import com.formasiserver.domain.auth.security.RefreshTokenCookieFactory;
import com.formasiserver.domain.survey.service.SurveyService;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.entity.UserStatus;
import com.formasiserver.domain.user.repository.UserRepository;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@SpringBootTest
@AutoConfigureMockMvc
class AccountWithdrawalApiTest {

    private static final String ME = "/api/v1/users/me";
    private static final String KAKAO_WEBHOOK = "/api/v1/auth/kakao/unlink";
    private static final String TEST_APP_ID = "12345";
    private static final String TEST_ADMIN_KEY = UUID.randomUUID().toString();
    private static final String WEBHOOK_AUTHORIZATION = "KakaoAK " + TEST_ADMIN_KEY;
    private final List<UUID> createdUsers = new ArrayList<>();

    @DynamicPropertySource
    static void kakaoWebhookProperties(DynamicPropertyRegistry registry) {
        registry.add("auth.kakao-app-id", () -> TEST_APP_ID);
        registry.add("auth.kakao-admin-key", () -> TEST_ADMIN_KEY);
    }

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JwtProvider jwtProvider;
    @Autowired
    private UserRepository userRepository;
    @MockitoBean
    private KakaoClient kakaoClient;
    @MockitoSpyBean
    private SurveyService surveyService;

    @AfterEach
    void removeMembers() {
        userRepository.deleteAllById(createdUsers);
    }

    @Test
    void requiresBearerAuthentication() throws Exception {
        mvc.perform(delete(ME)).andExpect(status().isUnauthorized());
        verifyNoInteractions(kakaoClient);
    }

    @Test
    void withdrawsOnlyTheAuthenticatedMemberAndAllowsAnIdenticalRetry() throws Exception {
        User member = createMember();
        User other = createMember();
        String access = access(member);
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return null;
        }).when(kakaoClient).unlink(member.getKakaoId());

        mvc.perform(delete(ME).header(HttpHeaders.AUTHORIZATION, access).param("userId", other.getUserId().toString()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(cookie().maxAge(RefreshTokenCookieFactory.NAME, 0))
                .andExpect(cookie().path(RefreshTokenCookieFactory.NAME, "/api/v1/auth"));
        mvc.perform(delete(ME).header(HttpHeaders.AUTHORIZATION, access))
                .andExpect(status().isOk())
                .andExpect(cookie().maxAge(RefreshTokenCookieFactory.NAME, 0));
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, access))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCOUNT_WITHDRAWN"));

        User withdrawn = reload(member);
        assertThat(withdrawn.getKakaoId()).isNull();
        assertThat(withdrawn.getStatus()).isEqualTo(UserStatus.WITHDRAWN);
        assertThat(reload(other).getKakaoId()).isEqualTo(other.getKakaoId());
        verify(kakaoClient).unlink(member.getKakaoId());
    }

    @Test
    void keepsTheAccountAndKakaoIdWhenUnlinkFailsThenRetries() throws Exception {
        User member = createMember();
        doThrow(new ApiException(ErrorCode.KAKAO_UNLINK_UNAVAILABLE)).doNothing()
                .when(kakaoClient).unlink(member.getKakaoId());

        mvc.perform(withdrawal(member))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("KAKAO_UNLINK_UNAVAILABLE"))
                .andExpect(cookie().doesNotExist(RefreshTokenCookieFactory.NAME));
        User pending = reload(member);
        assertThat(pending.getStatus()).isEqualTo(UserStatus.PENDING);
        assertThat(pending.getKakaoId()).isEqualTo(member.getKakaoId());

        mvc.perform(withdrawal(member)).andExpect(status().isOk());
        assertThat(reload(member).getStatus()).isEqualTo(UserStatus.WITHDRAWN);
        verify(kakaoClient, times(2)).unlink(member.getKakaoId());
    }

    @Test
    void retriesKakaoUnlinkAndCompletesWithdrawalAfterDatabaseFailure() throws Exception {
        User member = createMember();
        doThrow(new DataAccessResourceFailureException("Simulated database failure")).doCallRealMethod()
                .when(surveyService).settleSurveysOnWithdrawal(member.getUserId());

        mvc.perform(withdrawal(member))
                .andExpect(status().isInternalServerError())
                .andExpect(cookie().doesNotExist(RefreshTokenCookieFactory.NAME));
        User pending = reload(member);
        assertThat(pending.getStatus()).isEqualTo(UserStatus.PENDING);
        assertThat(pending.getKakaoId()).isEqualTo(member.getKakaoId());
        verify(kakaoClient).unlink(member.getKakaoId());

        mvc.perform(withdrawal(member)).andExpect(status().isOk());
        assertThat(reload(member).getStatus()).isEqualTo(UserStatus.WITHDRAWN);
        verify(kakaoClient, times(2)).unlink(member.getKakaoId());
    }

    @Test
    void rejectsWebhookWithMissingOrWrongCredentialsAndWrongAppId() throws Exception {
        User member = createMember();

        mvc.perform(webhook(member, TEST_APP_ID, "UNLINK_FROM_APPS"))
                .andExpect(status().isUnauthorized());
        mvc.perform(webhook(member, TEST_APP_ID, "UNLINK_FROM_APPS")
                        .header(HttpHeaders.AUTHORIZATION, access(member)))
                .andExpect(status().isUnauthorized());
        mvc.perform(webhook(member, "54321", "UNLINK_FROM_APPS")
                        .header(HttpHeaders.AUTHORIZATION, WEBHOOK_AUTHORIZATION))
                .andExpect(status().isUnauthorized());
        mvc.perform(webhook(member, TEST_APP_ID, "UNKNOWN")
                        .header(HttpHeaders.AUTHORIZATION, WEBHOOK_AUTHORIZATION))
                .andExpect(status().isBadRequest());

        assertThat(reload(member).getStatus()).isEqualTo(UserStatus.PENDING);
        verifyNoInteractions(kakaoClient);
    }

    @Test
    void handlesWebhookAndDuplicateWithoutCallingKakao() throws Exception {
        User member = createMember();
        member.changeNickname("테스트회원");
        userRepository.saveAndFlush(member);

        mvc.perform(authorizedWebhook(member)).andExpect(status().isOk()).andExpect(content().string(""));
        mvc.perform(authorizedWebhook(member)).andExpect(status().isOk()).andExpect(content().string(""));
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, access(member)))
                .andExpect(status().isForbidden());

        User withdrawn = reload(member);
        assertThat(withdrawn.getStatus()).isEqualTo(UserStatus.WITHDRAWN);
        assertThat(withdrawn.getKakaoId()).isNull();
        assertThat(withdrawn.getNickname()).isNull();
        verify(surveyService).settleSurveysOnWithdrawal(member.getUserId());
        verifyNoInteractions(kakaoClient);
    }

    @Test
    void webhookAcknowledgesInternalFailureAndRollsBackWithdrawal() throws Exception {
        User member = createMember();
        doThrow(new DataAccessResourceFailureException("Simulated database failure"))
                .when(surveyService).settleSurveysOnWithdrawal(member.getUserId());

        mvc.perform(authorizedWebhook(member)).andExpect(status().isOk()).andExpect(content().string(""));

        User pending = reload(member);
        assertThat(pending.getStatus()).isEqualTo(UserStatus.PENDING);
        assertThat(pending.getKakaoId()).isEqualTo(member.getKakaoId());
        verifyNoInteractions(kakaoClient);
    }

    @Test
    void webhookOverlappingTheWithdrawalApiSettlesOnce() throws Exception {
        User member = createMember();
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            doAnswer(invocation -> {
                executor.submit(() -> mvc.perform(authorizedWebhook(member)).andExpect(status().isOk()))
                        .get(10, TimeUnit.SECONDS);
                return null;
            }).when(kakaoClient).unlink(member.getKakaoId());

            mvc.perform(withdrawal(member)).andExpect(status().isOk());
        }
        assertThat(reload(member).getStatus()).isEqualTo(UserStatus.WITHDRAWN);
        verify(surveyService).settleSurveysOnWithdrawal(member.getUserId());
        verify(kakaoClient).unlink(member.getKakaoId());
    }

    private MockHttpServletRequestBuilder authorizedWebhook(User member) {
        return webhook(member, TEST_APP_ID, "UNLINK_FROM_APPS")
                .header(HttpHeaders.AUTHORIZATION, WEBHOOK_AUTHORIZATION);
    }

    private MockHttpServletRequestBuilder webhook(User member, String appId, String referrerType) {
        return post(KAKAO_WEBHOOK).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .formField("app_id", appId)
                .formField("user_id", member.getKakaoId())
                .formField("referrer_type", referrerType);
    }

    private User createMember() {
        String kakaoId = Long.toString(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        User member = userRepository.saveAndFlush(User.of(kakaoId));
        createdUsers.add(member.getUserId());
        return member;
    }

    private User reload(User member) {
        return userRepository.findById(member.getUserId()).orElseThrow();
    }

    private MockHttpServletRequestBuilder withdrawal(User member) {
        return delete(ME).header(HttpHeaders.AUTHORIZATION, access(member));
    }

    private String access(User member) {
        return "Bearer " + jwtProvider.issueAccessToken(member.getUserId()).value();
    }
}
