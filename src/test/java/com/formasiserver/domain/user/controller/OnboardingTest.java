package com.formasiserver.domain.user.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.formasiserver.domain.auth.jwt.JwtProvider;
import com.formasiserver.domain.auth.repository.AuthTokenRedisRepository;
import com.formasiserver.domain.auth.security.RefreshTokenCookieFactory;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.entity.UserRole;
import com.formasiserver.domain.user.entity.UserStatus;
import com.formasiserver.domain.user.repository.UserRepository;
import com.formasiserver.domain.user.service.AccountWithdrawalService;
import jakarta.servlet.http.Cookie;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = "AUTH_ALLOWED_ORIGINS=https://form.example")
@AutoConfigureMockMvc
class OnboardingTest {

    private static final String ONBOARDING = "/api/v1/users/me/onboarding";
    private static final String ME = "/api/v1/users/me";
    private static final String MY_PROFILE = "/api/v1/users/me/profile";

    private final List<UUID> createdUsers = new ArrayList<>();

    @Autowired
    private MockMvc mvc;
    @Autowired
    private JwtProvider jwtProvider;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private AccountWithdrawalService withdrawalService;
    @Autowired
    private AuthTokenRedisRepository tokens;
    @Autowired
    private TransactionTemplate transactionTemplate;

    @AfterEach
    void removeTestUsers() {
        for (UUID userId : createdUsers) {
            jdbcTemplate.update("DELETE FROM profile_change_log WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM user_profile_pets WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM user_profile_fields WHERE user_id = ?", userId);
            jdbcTemplate.update("DELETE FROM user_profile WHERE user_id = ?", userId);
            userRepository.deleteById(userId);
        }
    }

    @Test
    void withdrawalDeletesPersonalDataAndBlocksExistingTokensAfterCommit() throws Exception {
        UUID userId = newMember();
        String kakaoId = userRepository.findById(userId).orElseThrow().getKakaoId();
        String access = access(userId);
        String nickname = nickname();
        mvc.perform(onboarding(access, requiredProfile(nickname)
                        .replace("\"fields\":", "\"petExperience\":\"CURRENT\",\"pets\":[\"DOG\"],\"fields\":")))
                .andExpect(status().isOk());
        mvc.perform(profileUpdate(access, """
                {"nickname":"%s","gender":"FEMALE","occupation":"EMPLOYEE","fields":["LAW"],
                 "petExperience":"CURRENT","pets":["DOG"]}
                """.formatted(nickname)))
                .andExpect(status().isOk());
        mvc.perform(put("/api/v1/notifications/push-registrations").header(HttpHeaders.AUTHORIZATION, access)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fid\":\"cAbcdefghijklmnopqrstu\"}"))
                .andExpect(status().isOk());

        var refresh = jwtProvider.issueRefreshToken(userId);
        var verifiedRefresh = jwtProvider.verifyRefreshToken(refresh.value());
        tokens.saveRefresh(userId, refresh);
        try {
            transactionTemplate.executeWithoutResult(status -> {
                withdrawalService.withdraw(userId);
                status.setRollbackOnly();
            });
            assertThat(tokens.isCurrentRefresh(verifiedRefresh, refresh.value())).isTrue();
            assertThat(countRows("web_push_registration", userId)).isOne();
            assertThat(countRows("profile_change_log", userId)).isOne();
            assertThat(userRepository.findById(userId).orElseThrow().getStatus()).isEqualTo(UserStatus.ACTIVE);

            withdrawalService.withdraw(userId);
            withdrawalService.withdraw(userId);

            User withdrawn = userRepository.findById(userId).orElseThrow();
            assertThat(withdrawn.getStatus()).isEqualTo(UserStatus.WITHDRAWN);
            assertThat(withdrawn.getKakaoId()).isNull();
            assertThat(withdrawn.getNickname()).isNull();
            assertThat(withdrawn.getBirthDate()).isNull();
            assertThat(withdrawn.isNotificationEnabled()).isFalse();
            assertThat(userRepository.findByKakaoId(kakaoId)).isEmpty();
            for (String table : List.of("user_profile", "user_profile_fields", "user_profile_pets",
                    "profile_change_log", "web_push_registration")) {
                assertThat(countRows(table, userId)).as(table).isZero();
            }
            assertThat(tokens.isCurrentRefresh(verifiedRefresh, refresh.value())).isTrue();
            mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, access))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("ACCOUNT_WITHDRAWN"));
            mvc.perform(post("/api/v1/auth/refresh").header(HttpHeaders.ORIGIN, "https://form.example")
                            .cookie(new Cookie(RefreshTokenCookieFactory.NAME, refresh.value())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error.code").value("ACCOUNT_WITHDRAWN"));
        } finally {
            tokens.revokeRefresh(userId, refresh.value());
        }
    }

    @Test
    void updatesOnlyTheSignedInMembersProfileAndLogsActualChanges() throws Exception {
        UUID userId = newMember();
        UUID otherId = newMember();
        String access = access(userId);
        String oldNickname = nickname();
        String newNickname = nickname();
        String otherNickname = nickname();
        mvc.perform(onboarding(access, requiredProfile(oldNickname).replace("\"fields\":",
                        "\"region\": \"SEOUL\", \"petExperience\": \"CURRENT\", \"pets\": [\"DOG\"], \"fields\":")))
                .andExpect(status().isOk());
        mvc.perform(onboarding(access(otherId), requiredProfile(otherNickname))).andExpect(status().isOk());
        String update = """
                {"nickname": "%s", "gender": "FEMALE", "occupation": "EMPLOYEE", "fields": ["LAW", "OTHER"],
                 "fieldOther": "환경 연구", "birthDate": "2020-01-01", "age": 99, "userId": "%s"}
                """.formatted(newNickname, otherId);
        mvc.perform(profileUpdate(access, update))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value(newNickname))
                .andExpect(jsonPath("$.data.gender").value("FEMALE"))
                .andExpect(jsonPath("$.data.fields").value(containsInAnyOrder("LAW", "OTHER")))
                .andExpect(jsonPath("$.data.fieldOther").value("환경 연구"))
                .andExpect(jsonPath("$.data.pets").isEmpty())
                .andExpect(jsonPath("$.data.region").isEmpty());
        assertThat(userRepository.findById(userId).orElseThrow().getBirthDate()).isEqualTo(LocalDate.of(2000, 1, 1));
        assertThat(userRepository.findById(otherId).orElseThrow().getNickname()).isEqualTo(otherNickname);
        assertThat(countRows("profile_change_log", otherId)).isZero();
        assertThat(changedItems(userId)).containsExactlyInAnyOrder(
                "nickname", "gender", "region", "petExperience", "fields", "fieldOther", "pets");

        mvc.perform(profileUpdate(access, update.replace("\"LAW\", \"OTHER\"", "\"OTHER\", \"LAW\"")))
                .andExpect(status().isOk());
        assertThat(countRows("profile_change_log", userId)).isOne();
        mvc.perform(profileUpdate(access, update.replace("환경 연구", "교육 연구")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.fieldOther").value("교육 연구"));
        assertThat(countRows("profile_change_log", userId)).isEqualTo(2);
        assertThat(changedItems(userId)).containsExactly("fieldOther");
    }

    @Test
    void rejectsProfileEditsBeforeOnboardingAndKeepsProfileOnNicknameConflict() throws Exception {
        UUID userId = newMember();
        UUID otherId = newMember();
        String access = access(userId);
        String oldNickname = nickname();
        String otherNickname = nickname();
        String update = requiredProfile(otherNickname.toLowerCase(Locale.ROOT)).replace("MALE", "FEMALE");

        mvc.perform(put(MY_PROFILE).contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isUnauthorized());
        mvc.perform(profileUpdate(access, update))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("PROFILE_REQUIRED"));
        mvc.perform(onboarding(access, requiredProfile(oldNickname))).andExpect(status().isOk());
        mvc.perform(onboarding(access(otherId), requiredProfile(otherNickname))).andExpect(status().isOk());
        mvc.perform(profileUpdate(access, update))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("NICKNAME_ALREADY_IN_USE"));
        mvc.perform(get(MY_PROFILE).header(HttpHeaders.AUTHORIZATION, access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value(oldNickname))
                .andExpect(jsonPath("$.data.gender").value("MALE"));
        assertThat(countRows("profile_change_log", userId)).isZero();
    }

    @Test
    void storesTheWholeProfileAndReadsActiveWithTheSameAccessToken() throws Exception {
        UUID userId = newMember();
        UUID otherId = newMember();
        String access = access(userId);
        String nickname = nickname();
        mvc.perform(get(MY_PROFILE))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(MY_PROFILE).header(HttpHeaders.AUTHORIZATION, access))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("PROFILE_REQUIRED"));
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.age").isEmpty())
                .andExpect(jsonPath("$.data.status").value("PENDING"));
        mvc.perform(onboarding(access, """
                {
                  "nickname": "%s", "birthDate": "2000-01-01", "gender": "MALE",
                  "occupation": "OTHER", "occupationOther": "현장 연구",
                  "fields": ["DESIGN", "OTHER"], "fieldOther": "환경 연구", "region": "SEOUL",
                  "householdComposition": "OTHER", "householdCompositionOther": "동료와 거주",
                  "householdSize": "TWO", "maritalStatus": "OTHER", "maritalStatusOther": "직접 작성",
                  "childrenCount": "NONE", "petExperience": "PAST", "pets": ["DOG", "CAT"], "driverLicense": "CLASS_1"
                }
                """.formatted(nickname)).header("X-User-Id", otherId).param("userId", otherId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(userId.toString()))
                .andExpect(jsonPath("$.data.nickname").value(nickname))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        mvc.perform(get(ME).header(HttpHeaders.AUTHORIZATION, access))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value(nickname))
                .andExpect(jsonPath("$.data.age").isNumber())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        mvc.perform(get(MY_PROFILE).header(HttpHeaders.AUTHORIZATION, access)
                        .param("userId", otherId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value(nickname))
                .andExpect(jsonPath("$.data.age").isNumber())
                .andExpect(jsonPath("$.data.birthDate").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.gender").value("MALE"))
                .andExpect(jsonPath("$.data.occupation").value("OTHER"))
                .andExpect(jsonPath("$.data.occupationOther").value("현장 연구"))
                .andExpect(jsonPath("$.data.fields").value(containsInAnyOrder("DESIGN", "OTHER")))
                .andExpect(jsonPath("$.data.fieldOther").value("환경 연구"))
                .andExpect(jsonPath("$.data.region").value("SEOUL"))
                .andExpect(jsonPath("$.data.householdComposition").value("OTHER"))
                .andExpect(jsonPath("$.data.householdCompositionOther").value("동료와 거주"))
                .andExpect(jsonPath("$.data.householdSize").value("TWO"))
                .andExpect(jsonPath("$.data.maritalStatus").value("OTHER"))
                .andExpect(jsonPath("$.data.maritalStatusOther").value("직접 작성"))
                .andExpect(jsonPath("$.data.childrenCount").value("NONE"))
                .andExpect(jsonPath("$.data.petExperience").value("PAST"))
                .andExpect(jsonPath("$.data.pets").value(containsInAnyOrder("DOG", "CAT")))
                .andExpect(jsonPath("$.data.driverLicense").value("CLASS_1"));
        assertThat(userRepository.findById(userId).orElseThrow().getBirthDate()).isEqualTo(LocalDate.of(2000, 1, 1));

        assertThat(jdbcTemplate.queryForMap("SELECT * FROM user_profile WHERE user_id = ?", userId))
                .containsEntry("job_etc", "현장 연구")
                .containsEntry("household_etc", "동료와 거주")
                .containsEntry("marital_status_etc", "직접 작성")
                .containsEntry("children", "NONE");
        assertThat(jdbcTemplate.queryForList(
                "SELECT field FROM user_profile_fields WHERE user_id = ?", String.class, userId))
                .containsExactlyInAnyOrder("DESIGN", "OTHER");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT field_etc FROM user_profile_fields WHERE user_id = ? AND field = 'OTHER'",
                String.class, userId)).isEqualTo("환경 연구");
        assertThat(jdbcTemplate.queryForList(
                "SELECT pet_type FROM user_profile_pets WHERE user_id = ?", String.class, userId))
                .containsExactlyInAnyOrder("DOG", "CAT");
        assertPendingWithoutProfile(otherId);

        mvc.perform(onboarding(access, requiredProfile(nickname())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ONBOARDING_ALREADY_COMPLETED"));
        assertThat(userRepository.findById(userId).orElseThrow().getNickname()).isEqualTo(nickname);
        assertThat(countRows("user_profile_fields", userId)).isEqualTo(2);
    }

    @Test
    void validatesBirthDateBeforeSavingTheProfile() throws Exception {
        UUID userId = newMember();
        String access = access(userId);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        LocalDate adultDate = today.minusYears(14);
        LocalDate underageDate = adultDate.plusDays(1);
        String profile = requiredProfile(nickname());
        mvc.perform(onboarding(access, profile.replace("2000-01-01", underageDate.toString())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("UNDER_MINIMUM_AGE"));
        mvc.perform(onboarding(access, profile.replace("2000-01-01", today.plusDays(1).toString())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BIRTH_DATE_UNAVAILABLE"));
        mvc.perform(onboarding(access, profile.replace("\"birthDate\": \"2000-01-01\", ", "")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("BIRTH_DATE_UNAVAILABLE"));
        assertPendingWithoutProfile(userId);
        mvc.perform(onboarding(access, profile.replace("2000-01-01", adultDate.toString())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        assertThat(userRepository.findById(userId).orElseThrow().getBirthDate()).isEqualTo(adultDate);
    }

    @Test
    void rejectsARequestWithoutRequiredFields() throws Exception {
        UUID userId = newMember();
        mvc.perform(onboarding(access(userId), "{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.errors[*].field").isArray())
                .andExpect(jsonPath("$.error.errors.length()").value(4));
        assertPendingWithoutProfile(userId);
    }

    @Test
    void rejectsAnUnknownChoiceCode() throws Exception {
        UUID userId = newMember();
        mvc.perform(onboarding(access(userId), requiredProfile(nickname()).replace("\"MALE\"", "\"UNKNOWN\"")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.errors[0].field").value("gender"));
        assertPendingWithoutProfile(userId);
    }

    @Test
    void validatesOtherTextDuplicateFieldsAndPetExperience() throws Exception {
        UUID userId = newMember();
        mvc.perform(onboarding(access(userId), """
                {
                  "nickname": "%s", "birthDate": "2000-01-01", "gender": "FEMALE", "occupation": "OTHER",
                  "fields": ["OTHER", "OTHER"], "fieldOther": " ",
                  "maritalStatus": "OTHER", "maritalStatusOther": "123456789012345678901",
                  "householdCompositionOther": "가구 구성 선택 없음", "petExperience": "NEVER", "pets": ["DOG"]
                }
                """.formatted(nickname())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.errors.length()").value(6));
        assertPendingWithoutProfile(userId);
    }

    @Test
    void preservesAnExistingBirthDateAndStoresOnlyForTheAuthenticatedMember() throws Exception {
        UUID userId = newMember();
        UUID otherId = newMember();
        jdbcTemplate.update("UPDATE users SET birth_date = ? WHERE user_id = ?", LocalDate.of(2000, 1, 1), userId);
        String body = """
                {
                  "nickname": "%s", "gender": "MALE", "occupation": "EMPLOYEE", "fields": ["LAW"],
                  "userId": "%s", "role": "ADMIN", "status": "SUSPENDED", "birthDate": "2001-01-01"
                }
                """.formatted(nickname(), otherId);
        mvc.perform(onboarding(access(userId), body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(userId.toString()))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"));
        User storedUser = userRepository.findById(userId).orElseThrow();
        assertThat(storedUser.getRole()).isEqualTo(UserRole.USER);
        assertThat(storedUser.getBirthDate()).isEqualTo(LocalDate.of(2000, 1, 1));
        assertPendingWithoutProfile(otherId);
    }

    @Test
    void serializesTwoSubmissionsForTheSameMember() throws Exception {
        UUID userId = newMember();
        String access = access(userId);
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MockHttpServletResponse> first = executor.submit(() -> submitAtBarrier(start, access, nickname()));
            Future<MockHttpServletResponse> second = executor.submit(() -> submitAtBarrier(start, access, nickname()));
            MockHttpServletResponse firstResponse = first.get(10, TimeUnit.SECONDS);
            MockHttpServletResponse secondResponse = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(firstResponse.getStatus(), secondResponse.getStatus())).containsExactlyInAnyOrder(200, 409);
            MockHttpServletResponse conflict = firstResponse.getStatus() == 409 ? firstResponse : secondResponse;
            assertThat(conflict.getContentAsString()).contains("ONBOARDING_ALREADY_COMPLETED");
        }
        assertThat(countRows("user_profile", userId)).isOne();
        assertThat(countRows("user_profile_fields", userId)).isOne();
        assertThat(countRows("user_profile_pets", userId)).isZero();
    }

    @Test
    void letsOnlyOneMemberCompleteWithTheSameNicknameIgnoringCase() throws Exception {
        UUID firstUser = newMember();
        UUID secondUser = newMember();
        String nickname = nickname();
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Future<MockHttpServletResponse> first = executor.submit(() -> submitAtBarrier(start, access(firstUser), nickname));
            Future<MockHttpServletResponse> second = executor.submit(
                    () -> submitAtBarrier(start, access(secondUser), "a" + nickname.substring(1)));
            MockHttpServletResponse firstResponse = first.get(10, TimeUnit.SECONDS);
            MockHttpServletResponse secondResponse = second.get(10, TimeUnit.SECONDS);
            assertThat(List.of(firstResponse.getStatus(), secondResponse.getStatus())).containsExactlyInAnyOrder(200, 409);
            UUID loser = firstResponse.getStatus() == 409 ? firstUser : secondUser;
            MockHttpServletResponse conflict = firstResponse.getStatus() == 409 ? firstResponse : secondResponse;
            assertThat(conflict.getContentAsString()).contains("NICKNAME_ALREADY_IN_USE");
            assertPendingWithoutProfile(loser);
        }
    }

    @Test
    void rollsBackTheMemberAndProfileWhenSavingAPetFails() throws Exception {
        UUID userId = newMember();
        jdbcTemplate.update("""
                INSERT INTO user_profile_pets (user_id, pet_type, created_at, updated_at)
                VALUES (?, 'DOG', now(), now())
                """, userId);
        String body = requiredProfile(nickname()).replace("}", ",\"petExperience\": \"CURRENT\", \"pets\": [\"DOG\"]}");
        mvc.perform(onboarding(access(userId), body))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_SERVER_ERROR"));
        User storedUser = userRepository.findById(userId).orElseThrow();
        assertThat(storedUser.getStatus()).isEqualTo(UserStatus.PENDING);
        assertThat(storedUser.getNickname()).isNull();
        assertThat(storedUser.getBirthDate()).isNull();
        assertThat(countRows("user_profile", userId)).isZero();
        assertThat(countRows("user_profile_fields", userId)).isZero();
        assertThat(countRows("user_profile_pets", userId)).isOne();
    }

    private void assertPendingWithoutProfile(UUID userId) {
        User user = userRepository.findById(userId).orElseThrow();
        assertThat(user.getStatus()).isEqualTo(UserStatus.PENDING);
        assertThat(user.getNickname()).isNull();
        assertThat(user.getBirthDate()).isNull();
        assertThat(countRows("user_profile", userId)).isZero();
        assertThat(countRows("user_profile_fields", userId)).isZero();
        assertThat(countRows("user_profile_pets", userId)).isZero();
    }

    private int countRows(String table, UUID userId) {
        return jdbcTemplate.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id = ?", Integer.class, userId);
    }

    private MockHttpServletResponse submitAtBarrier(CyclicBarrier start, String access, String nickname) throws Exception {
        start.await(5, TimeUnit.SECONDS);
        return mvc.perform(onboarding(access, requiredProfile(nickname))).andReturn().getResponse();
    }

    private UUID newMember() {
        UUID userId = userRepository.saveAndFlush(User.of(UUID.randomUUID().toString())).getUserId();
        createdUsers.add(userId);
        return userId;
    }

    private String access(UUID userId) {
        return "Bearer " + jwtProvider.issueAccessToken(userId).value();
    }

    private String nickname() {
        return "A" + UUID.randomUUID().toString().substring(0, 8);
    }

    private String requiredProfile(String nickname) {
        return """
                {"nickname": "%s", "birthDate": "2000-01-01", "gender": "MALE", "occupation": "EMPLOYEE", "fields": ["LAW"]}
                """.formatted(nickname);
    }

    private MockHttpServletRequestBuilder onboarding(String access, String body) {
        return post(ONBOARDING).header(HttpHeaders.AUTHORIZATION, access)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MockHttpServletRequestBuilder profileUpdate(String access, String body) {
        return put(MY_PROFILE).header(HttpHeaders.AUTHORIZATION, access)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private List<String> changedItems(UUID userId) {
        return jdbcTemplate.queryForList("""
                SELECT unnest(changed_items)
                FROM (
                    SELECT changed_items FROM profile_change_log WHERE user_id = ? ORDER BY id DESC LIMIT 1
                ) latest
                """, String.class, userId);
    }
}
