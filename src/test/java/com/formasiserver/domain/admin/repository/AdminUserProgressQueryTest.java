package com.formasiserver.domain.admin.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;

import com.formasiserver.domain.admin.dto.BlockedStage;
import com.formasiserver.domain.admin.dto.UserProgress;
import com.formasiserver.domain.admin.dto.response.AdminUserProgressListResponse.Item;
import com.formasiserver.domain.admin.service.AdminService;
import com.formasiserver.domain.helptime.service.HelpTimeService;
import com.formasiserver.domain.notification.service.NotificationService;
import com.formasiserver.domain.survey.infra.SurveyScreenshotStorage;
import com.formasiserver.domain.survey.repository.SurveyRepository;
import com.formasiserver.domain.survey.service.SurveyService;
import com.formasiserver.domain.user.entity.UserStatus;
import com.formasiserver.global.config.QuerydslConfig;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({AdminService.class, QuerydslConfig.class})
@MockitoBean(types = {SurveyScreenshotStorage.class, HelpTimeService.class, SurveyService.class, NotificationService.class})
class AdminUserProgressQueryTest {

    private static final Instant SIGNUP = Instant.parse("2026-12-01T00:00:00Z");

    @Autowired
    private AdminService adminService;
    @MockitoSpyBean
    private SurveyRepository surveyRepository;
    @MockitoSpyBean
    private AdminUserProgressRepository userProgressRepository;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void batchesAllResultsWithoutChangingTheirOrder() {
        UUID oldest = user("BatchLast", "USER", "PENDING", SIGNUP);
        survey(oldest, 1, "GENERAL", SIGNUP);
        jdbc.update("""
                insert into users (user_id, nickname, role, status, created_at, updated_at)
                select gen_random_uuid(), 'Batch' || lpad(number::text, 5, '0'),
                    'USER', 'PENDING', ?, ?
                from generate_series(1, 10000) as number
                """, Timestamp.from(SIGNUP.plusSeconds(1)), Timestamp.from(SIGNUP.plusSeconds(1)));

        Pageable unpaged = Pageable.unpaged();
        var results = adminService.findUserProgress("Batch", false, unpaged);
        assertThat(results.getContent()).hasSize(10_001);
        assertThat(results.getContent().getLast().userId()).isEqualTo(oldest);
        assertThat(results.getContent().getLast().surveyCount()).isEqualTo(1);

        List<UUID> firstBatch = results.getContent().subList(0, 10_000).stream().map(UserProgress::userId).toList();
        List<UUID> lastBatch = List.of(oldest);
        var queries = inOrder(userProgressRepository, surveyRepository);
        queries.verify(userProgressRepository).findUsers("Batch", false, unpaged);
        queries.verify(userProgressRepository).findResponseProgress(firstBatch);
        queries.verify(surveyRepository).findUserSurveyProgress(firstBatch);
        queries.verify(userProgressRepository).findTimeActivity(firstBatch);
        queries.verify(userProgressRepository).findResponseProgress(lastBatch);
        queries.verify(surveyRepository).findUserSurveyProgress(lastBatch);
        queries.verify(userProgressRepository).findTimeActivity(lastBatch);
        queries.verifyNoMoreInteractions();
    }

    @Test
    void filtersEligibleAccountsBeforePagingAndUsesUserIdToBreakTies() {
        UUID complete = user("ProgressC", "ADMIN", "ACTIVE", SIGNUP.plusSeconds(2));
        UUID suspended = user("ProgressS", "USER", "SUSPENDED", SIGNUP);
        UUID pending = user("ProgressP", "USER", "PENDING", SIGNUP);
        UUID withdrawn = user("ProgressW", "USER", "WITHDRAWN", SIGNUP.plusSeconds(3));
        UUID unnamed = user(null, "USER", "PENDING", SIGNUP);
        long survey = survey(complete, 1, "GENERAL", SIGNUP);
        finish(survey, suspended, SIGNUP.plusSeconds(20));
        finish(survey(suspended, 1, "GENERAL", SIGNUP), complete, SIGNUP.plusSeconds(20));
        onboarding(complete);
        UUID issuer = jdbc.queryForObject("select user_id from users where role = 'BONUS_ISSUER'", UUID.class);
        jdbc.update("update users set nickname = 'ProgressI' where user_id = ?", issuer);

        List<UUID> blockedIds = List.of(suspended, pending).stream()
                .sorted(Comparator.comparing(UUID::toString)).toList();
        var first = adminService.findUserProgress("  pRoGrEsS ", true, PageRequest.of(0, 1));
        var second = adminService.findUserProgress("progress", true, PageRequest.of(1, 1));
        assertThat(first).extracting(UserProgress::userId).containsExactly(blockedIds.getFirst());
        assertThat(first.hasNext()).isTrue();
        assertThat(second).extracting(UserProgress::userId).containsExactly(blockedIds.getLast());
        assertThat(second.hasNext()).isFalse();
        assertThat(adminService.findUserProgress("progress", false, Pageable.unpaged())).extracting(UserProgress::userId)
                .containsExactly(complete, blockedIds.getFirst(), blockedIds.getLast());
        assertThat(adminService.findUserProgress("", false, Pageable.unpaged())).extracting(UserProgress::userId)
                .contains(unnamed).doesNotContain(withdrawn, issuer);

        UserProgress empty = adminService.findUserProgress("ProgressP", true, Pageable.unpaged()).getContent().getFirst();
        assertThat(empty.status()).isEqualTo(UserStatus.PENDING);
        assertThat(empty.lastActivityAt()).isNull();
        assertThat(empty.firstSurveyAt()).isNull();
        assertThat(empty.firstConfirmedAt()).isNull();
        assertThat(empty.balanceMinutes()).isZero();
        assertThat(empty.confirmedCount()).isZero();
        assertThat(empty.surveyCount()).isZero();
        var suspendedProgress = adminService.findUserProgress("ProgressS", true, Pageable.unpaged()).getContent().getFirst();
        assertThat(suspendedProgress.status()).isEqualTo(UserStatus.SUSPENDED);
        assertThat(suspendedProgress.lastActivityAt()).isEqualTo(SIGNUP.plusSeconds(20));
    }

    @Test
    void sharesTheOriginalTargetAndDatedConfirmationRulesWithRecruitment() {
        UUID owner = user("GoalOwner", "USER", "ACTIVE", SIGNUP);
        UUID legacyOwner = user("GoalLegacy", "USER", "ACTIVE", SIGNUP);
        onboarding(owner);
        onboarding(legacyOwner);
        long first = survey(owner, 10, "GENERAL", SIGNUP);
        long legacy = survey(owner, null, "GENERAL", SIGNUP.plusSeconds(1));
        long later = survey(owner, 1, "GENERAL", SIGNUP.plusSeconds(2));
        long invalid = survey(legacyOwner, 0, "GENERAL", SIGNUP);
        long undated = survey(legacyOwner, 1, "GENERAL", SIGNUP.plusSeconds(1));
        Instant eighthDay = SIGNUP.plus(8, ChronoUnit.DAYS);
        finish(invalid, owner, SIGNUP.plusSeconds(20));
        finish(undated, owner, null);
        finish(legacy, legacyOwner, SIGNUP.plusSeconds(20));
        finish(later, legacyOwner, eighthDay.plusSeconds(1));
        for (int index = 0; index < 8; index++) {
            finish(first, user(null, "USER", "PENDING", SIGNUP), eighthDay.minusSeconds(8 - index));
        }
        finish(first, user(null, "USER", "PENDING", SIGNUP), null);
        finish(first, user(null, "USER", "PENDING", SIGNUP), eighthDay);
        jdbc.update("update survey set target_count = 20, status = 'OPEN', closed_at = null where id = ?", first);

        var progress = adminService.findUserProgress("GoalOwner", false, Pageable.unpaged()).getContent().getFirst();
        assertThat(progress.firstReachedAt()).isEqualTo(eighthDay);
        assertThat(progress.firstSurveyAt()).isEqualTo(SIGNUP);
        assertThat(progress.surveyCount()).isEqualTo(3);
        assertThat(progress.confirmedCount()).isEqualTo(2);
        assertThat(progress.firstConfirmedAt()).isEqualTo(SIGNUP.plusSeconds(20));
        assertThat(surveyRepository.findRecruitmentStats(List.of(first), eighthDay).getFirst().getReachedAt())
                .isEqualTo(progress.firstReachedAt());
        assertThat(adminService.findUserProgress("Goal", true, Pageable.unpaged()))
                .extracting(UserProgress::userId).containsExactly(legacyOwner);
        var legacyProgress = adminService.findUserProgress("GoalLegacy", true, Pageable.unpaged()).getContent().getFirst();
        assertThat(legacyProgress.firstReachedAt()).isNull();
        assertThat(legacyProgress.surveyCount()).isEqualTo(2);

        var allRows = adminService.listUserProgress("Goal", false, Pageable.unpaged()).content();
        assertThat(allRows).filteredOn(row -> row.userId().equals(owner)).singleElement()
                .extracting(Item::blockedStage).isNull();
        var blockedRows = adminService.listUserProgress("Goal", true, Pageable.unpaged()).content();
        assertThat(blockedRows).extracting(Item::userId).containsExactly(legacyOwner);
        assertThat(blockedRows.getFirst().blockedStage()).isEqualTo(BlockedStage.FIRST_SURVEY_ACHIEVEMENT);
    }

    @Test
    void excludesBenefitResponsesFromConfirmationAndSystemMovementsFromActivity() {
        UUID member = user("Activity", "USER", "ACTIVE", SIGNUP);
        onboarding(member);
        finish(survey(member, 1, "SIGNUP_BENEFIT", SIGNUP), member, SIGNUP.plusSeconds(30));
        Long account = jdbc.queryForObject("""
                insert into time_account (user_id, balance, bonus_balance, created_at, updated_at)
                values (?, 20, 5, now(), now()) returning id
                """, Long.class, member);
        movement(account, "SURVEY_TARGET_INCREASED", SIGNUP.plusSeconds(40));
        movement(account, "SURVEY_CLOSE_REFUND", SIGNUP.plusSeconds(50));
        movement(account, "SIGNUP_BONUS_EXPIRED", SIGNUP.plusSeconds(70));
        movement(account, "SURVEY_SLOT_EXPIRED_REFUND", SIGNUP.plusSeconds(80));
        movement(account, "SURVEY_RESPONSE_RECLAIMED", SIGNUP.plusSeconds(90));
        movement(account, "SURVEY_REPORT_CANCELED", SIGNUP.plusSeconds(100));

        var progress = adminService.findUserProgress("Activity", true, Pageable.unpaged()).getContent().getFirst();
        assertThat(progress.firstConfirmedAt()).isNull();
        assertThat(progress.confirmedCount()).isZero();
        assertThat(progress.surveyCount()).isZero();
        assertThat(progress.lastActivityAt()).isEqualTo(SIGNUP.plusSeconds(50));
        assertThat(progress.bonusGrantedAt()).isEqualTo(SIGNUP);
        assertThat(progress.balanceMinutes()).isEqualTo(25);
        assertThat(progress.bonusBalanceMinutes()).isEqualTo(5);
        assertThat(progress.bonusExpiresAt()).isEqualTo(SIGNUP.plus(30, ChronoUnit.DAYS));
        var row = adminService.listUserProgress("Activity", true, Pageable.unpaged()).content().getFirst();
        assertThat(row.blockedStage()).isEqualTo(BlockedStage.FIRST_RESPONSE);
        assertThat(row.balanceMinutes()).isEqualTo(25);
    }

    private UUID user(@Nullable String nickname, String role, String status, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into users (user_id, nickname, role, status, birth_date, created_at, updated_at)
                values (?, ?, ?, ?, date '2000-01-01', ?, ?)
                """, id, nickname, role, status, Timestamp.from(createdAt), Timestamp.from(createdAt));
        return id;
    }

    private void onboarding(UUID userId) {
        jdbc.update("""
                insert into user_profile (user_id, gender, job, created_at, updated_at)
                values (?, 'MALE', 'STUDENT', ?, ?)
                """, userId, Timestamp.from(SIGNUP), Timestamp.from(SIGNUP));
        jdbc.update("""
                insert into signup_bonus (user_id, granted_minutes, granted_at, expires_at, created_at, updated_at)
                values (?, 30, ?, ?, ?, ?)
                """, userId, Timestamp.from(SIGNUP), Timestamp.from(SIGNUP.plus(30, ChronoUnit.DAYS)),
                Timestamp.from(SIGNUP), Timestamp.from(SIGNUP));
    }

    private long survey(UUID registrant, @Nullable Integer initialTarget, String type, Instant createdAt) {
        return jdbc.queryForObject("""
                insert into survey (user_id, registered_by, survey_type, title, external_url, target_count,
                    initial_target_count, duration_minutes, pay_minutes, status, created_at, updated_at)
                values (
                    case when ? = 'GENERAL' then ? else (select user_id from users where role = 'BONUS_ISSUER') end,
                    case when ? = 'GENERAL' then null else ? end,
                    ?, 'Example', 'https://example.com', 10, ?, 5, 5, 'OPEN', ?, ?
                ) returning id
                """, Long.class, type, registrant, type, registrant, type, initialTarget,
                Timestamp.from(createdAt), Timestamp.from(createdAt));
    }

    private void finish(long surveyId, UUID respondent, @Nullable Instant submittedAt) {
        Instant startedAt = submittedAt == null ? SIGNUP : submittedAt.minusSeconds(10);
        jdbc.update("""
                insert into survey_response (survey_id, user_id, status, started_at, expires_at, submitted_at,
                    created_at, updated_at)
                values (?, ?, 'CONFIRMED', ?, ?, ?, ?, ?)
                """, surveyId, respondent, Timestamp.from(startedAt), Timestamp.from(startedAt.plusSeconds(600)),
                submittedAt == null ? null : Timestamp.from(submittedAt), Timestamp.from(startedAt), Timestamp.from(startedAt));
    }

    private void movement(long account, String type, Instant at) {
        Long transfer = jdbc.queryForObject("""
                insert into time_transfer (type, created_at, updated_at) values (?, ?, ?) returning id
                """, Long.class, type, Timestamp.from(at), Timestamp.from(at));
        jdbc.update("""
                insert into time_transaction (time_account_id, time_transfer_id, amount, bonus_amount,
                    balance_after, created_at, updated_at)
                values (?, ?, 1, 0, 25, ?, ?)
                """, account, transfer, Timestamp.from(at), Timestamp.from(at));
    }
}
