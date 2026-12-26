package com.formasiserver.domain.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.formasiserver.domain.notification.dto.NotificationResponse;
import com.formasiserver.domain.notification.entity.Notification.Type;
import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {"WEB_PUSH_ENABLED=true", "WEB_PUSH_POLL_INTERVAL=1d"})
@Transactional
class SignupBonusExpiryReminderTest {

    // 한국 시간 1월 1일 자정
    private static final Instant NOW = Instant.parse("2035-12-31T15:00:00Z");

    @Autowired private SignupBonusExpiryReminderScheduler scheduler;
    @Autowired private NotificationService notifications;
    @Autowired private JdbcTemplate jdbc;
    @MockitoBean(name = "webPushFirebaseApp") private FirebaseApp firebaseApp;
    @MockitoBean private FirebaseMessaging messaging;

    @ParameterizedTest
    @ValueSource(ints = {14, 7, 3, 1})
    void recordsOneReminderAndOnePushJobPerThreshold(int daysUntilExpiry) {
        UUID userId = createBonus(NOW.plus(daysUntilExpiry, ChronoUnit.DAYS), 15, true);
        jdbc.update("""
                INSERT INTO web_push_registration (fid, user_id, created_at, updated_at) VALUES (?, ?, now(), now())
                """, "c" + "2".repeat(21), userId);

        scheduler.remindExpiringBonuses(NOW);
        scheduler.remindExpiringBonuses(NOW.plus(1, ChronoUnit.HOURS));

        assertThat(notifications.findPage(userId, null, 10).content()).singleElement().satisfies(notification -> {
            assertThat(notification.type()).isEqualTo(Type.SIGNUP_BONUS_EXPIRING);
            assertThat(notification.daysUntilExpiry()).isEqualTo(daysUntilExpiry);
            assertThat(notification.surveyId()).isNull();
            assertThat(notification.surveyTitle()).isNull();
        });
        assertThat(jdbc.queryForList("""
                SELECT d.status FROM web_push_delivery d JOIN notification n ON n.id = d.notification_id
                WHERE n.recipient_id = ?
                """, String.class, userId)).containsExactly("PENDING");
        assertThat(jdbc.queryForObject("SELECT push_expires_at FROM notification WHERE recipient_id = ?",
                OffsetDateTime.class, userId).toInstant()).isEqualTo(NOW.plus(1, ChronoUnit.DAYS));
    }

    @Test
    void limitsThePushDeadlineToTheActualBonusExpiry() {
        Instant expiry = NOW.plus(1, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS);
        UUID userId = createBonus(expiry, 15, true);

        scheduler.remindExpiringBonuses(NOW.plus(9, ChronoUnit.HOURS));

        assertThat(jdbc.queryForObject("SELECT push_expires_at FROM notification WHERE recipient_id = ?",
                OffsetDateTime.class, userId).toInstant()).isEqualTo(expiry);
    }

    @Test
    void usesTheKoreanCalendarAndSavesInboxRemindersWithPushOptedOut() {
        UUID userId = createBonus(NOW.plus(14, ChronoUnit.DAYS).plus(23, ChronoUnit.HOURS), 15, false);
        jdbc.update("""
                INSERT INTO web_push_registration (fid, user_id, created_at, updated_at) VALUES (?, ?, now(), now())
                """, "d" + "2".repeat(21), userId);

        scheduler.remindExpiringBonuses(NOW.minusSeconds(1));
        assertThat(notifications.findPage(userId, null, 10).content()).isEmpty();

        scheduler.remindExpiringBonuses(NOW);
        scheduler.remindExpiringBonuses(NOW.plus(7, ChronoUnit.DAYS));
        assertThat(notifications.findPage(userId, null, 10).content())
                .extracting(NotificationResponse::daysUntilExpiry).containsExactly(7, 14);
        assertThat(jdbc.queryForList("""
                SELECT d.id FROM web_push_delivery d JOIN notification n ON n.id = d.notification_id
                WHERE n.recipient_id = ?
                """, Long.class, userId)).isEmpty();
    }

    @Test
    void skipsEmptyReclaimedExpiredAndInactiveBonuses() {
        Instant dueInThreeDays = NOW.plus(3, ChronoUnit.DAYS);
        UUID emptyBonus = createBonus(dueInThreeDays, 0, true);
        UUID reclaimedBonus = createBonus(dueInThreeDays, 15, true);
        jdbc.update("UPDATE signup_bonus SET reclaimed_at = ? WHERE user_id = ?", utc(NOW), reclaimedBonus);
        UUID expiredBonus = createBonus(NOW, 15, true);
        UUID inactiveUser = createBonus(dueInThreeDays, 15, true);
        jdbc.update("UPDATE users SET status = 'SUSPENDED' WHERE user_id = ?", inactiveUser);

        scheduler.remindExpiringBonuses(NOW);

        for (UUID userId : List.of(emptyBonus, reclaimedBonus, expiredBonus, inactiveUser)) {
            assertThat(notifications.findPage(userId, null, 10).content()).isEmpty();
        }
    }

    private UUID createBonus(Instant expiresAt, int balance, boolean pushEnabled) {
        UUID userId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (user_id, kakao_id, birth_date, role, status, notification_enabled,
                                   created_at, updated_at)
                VALUES (?, ?, DATE '2000-01-01', 'USER', 'ACTIVE', ?, now(), now())
                """, userId, userId.toString(), pushEnabled);
        jdbc.update("""
                INSERT INTO time_account (user_id, owner_type, bonus_balance, created_at, updated_at)
                VALUES (?, 'USER', ?, now(), now())
                """, userId, balance);
        jdbc.update("""
                INSERT INTO signup_bonus (user_id, granted_minutes, granted_at, expires_at, created_at, updated_at)
                VALUES (?, 15, ?, ?, now(), now())
                """, userId, utc(NOW.minus(15, ChronoUnit.DAYS)), utc(expiresAt));
        return userId;
    }

    private OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
