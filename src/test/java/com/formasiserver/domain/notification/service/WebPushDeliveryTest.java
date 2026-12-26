package com.formasiserver.domain.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.service.UserService;
import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {"WEB_PUSH_ENABLED=true", "WEB_PUSH_POLL_INTERVAL=1d"})
class WebPushDeliveryTest {

    private static final String FIRST_BROWSER = "c" + "1".repeat(21);
    private static final String SECOND_BROWSER = "d" + "1".repeat(21);

    @Autowired private NotificationService notifications;
    @Autowired private WebPushRegistrationService registrations;
    @Autowired private WebPushDeliveryScheduler worker;
    @Autowired private UserService userService;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private JdbcTemplate jdbc;

    @MockitoBean(name = "webPushFirebaseApp") private FirebaseApp firebaseApp;
    @MockitoBean private FirebaseMessaging messaging;

    private final List<UUID> users = new ArrayList<>();

    @AfterEach
    void deleteUsers() {
        users.forEach(user -> jdbc.update("DELETE FROM users WHERE user_id = ?", user));
    }

    @Test
    void recordsAndSendsOncePerBrowser() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        registrations.register(owner, SECOND_BROWSER);
        record(owner, 1);
        record(owner, 1);
        registrations.register(owner, FIRST_BROWSER);

        assertThat(notifications.findPage(owner, null, 10).content()).hasSize(1);
        assertThat(statuses(owner)).containsExactly("PENDING", "PENDING");
        when(messaging.send(any())).thenReturn("accepted");
        worker.sendPending();
        worker.sendPending();

        verify(messaging, times(2)).send(any());
        assertThat(statuses(owner)).containsExactly("SENT", "SENT");
    }

    @Test
    void rollsBackInboxAndDeliveryTogether() {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            record(owner, 1);
            assertThat(statuses(owner)).containsExactly("PENDING");
            transaction.setRollbackOnly();
        });

        assertThat(statuses(owner)).isEmpty();
        assertThat(notifications.findPage(owner, null, 10).content()).isEmpty();
        worker.sendPending();
        verifyNoInteractions(messaging);
    }

    @Test
    void turnsOffPendingPushesWithoutRemovingInboxNotifications() {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        userService.updateNotificationSettings(owner, false);
        record(owner, 2);
        userService.updateNotificationSettings(owner, true);
        worker.sendPending();

        verifyNoInteractions(messaging);
        assertThat(statuses(owner)).containsExactly("SKIPPED");
        assertThat(notifications.findPage(owner, null, 10).content()).hasSize(2);
    }

    @Test
    void skipsEarlierJobsAfterLogoutOrAnAccountSwitch() {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        registrations.register(owner, SECOND_BROWSER);
        record(owner, 1);
        registrations.unregister(owner, FIRST_BROWSER);
        registrations.register(owner, FIRST_BROWSER);
        registrations.register(member(), SECOND_BROWSER);

        worker.sendPending();
        verifyNoInteractions(messaging);
        assertThat(statuses(owner)).containsExactly("SKIPPED", "SKIPPED");
    }

    @Test
    void disablesOnlyUnregisteredBrowsersAndDoesNotRetryErrors() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        registrations.register(owner, SECOND_BROWSER);
        record(owner, 2);
        FirebaseMessagingException unregistered = error(MessagingErrorCode.UNREGISTERED);
        FirebaseMessagingException unavailable = error(MessagingErrorCode.UNAVAILABLE);
        when(messaging.send(any())).thenThrow(unregistered, unavailable).thenReturn("accepted");

        worker.sendPending();
        worker.sendPending();
        verify(messaging, times(2)).send(any());
        assertThat(statuses(owner)).containsExactlyInAnyOrder("INVALID_REGISTRATION", "SKIPPED", "FAILED");
        assertThat(disabled(owner)).containsExactly(FIRST_BROWSER);

        registrations.register(owner, FIRST_BROWSER);
        record(owner, 3);
        worker.sendPending();
        assertThat(disabled(owner)).isEmpty();
        assertThat(statuses(owner)).containsExactlyInAnyOrder(
                "INVALID_REGISTRATION", "SKIPPED", "FAILED", "SENT", "SENT");
    }

    @Test
    void doesNotDisableNewOwnerWhenOldAttemptReturnsUnregistered() throws Exception {
        UUID owner = member();
        UUID newOwner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        FirebaseMessagingException unregistered = error(MessagingErrorCode.UNREGISTERED);
        when(messaging.send(any())).thenAnswer(invocation -> {
            registrations.register(newOwner, FIRST_BROWSER);
            throw unregistered;
        });

        worker.sendPending();
        assertThat(disabled(newOwner)).isEmpty();
        assertThat(statuses(owner)).containsExactly("INVALID_REGISTRATION");
    }

    private void record(UUID ownerId, long responseId) {
        User owner = mock(User.class);
        when(owner.getUserId()).thenReturn(ownerId);
        Survey survey = mock(Survey.class);
        when(survey.getUser()).thenReturn(owner);
        when(survey.getId()).thenReturn(1L);
        when(survey.getTitle()).thenReturn("테스트 설문");
        notifications.recordNewSurveyResponse(survey, responseId, Instant.now());
    }

    private UUID member() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO users (user_id, kakao_id, birth_date, role, status, created_at, updated_at)
                VALUES (?, ?, DATE '2000-01-01', 'USER', 'ACTIVE', now(), now())
                """, id, id.toString());
        users.add(id);
        return id;
    }

    private List<String> statuses(UUID userId) {
        return jdbc.queryForList("""
                SELECT d.status FROM web_push_delivery d JOIN notification n ON n.id = d.notification_id
                WHERE n.recipient_id = ? ORDER BY d.id
                """, String.class, userId);
    }

    private List<String> disabled(UUID userId) {
        return jdbc.queryForList("""
                SELECT fid FROM web_push_registration WHERE user_id = ? AND disabled_at IS NOT NULL
                """, String.class, userId);
    }

    private static FirebaseMessagingException error(MessagingErrorCode code) {
        FirebaseMessagingException exception = mock(FirebaseMessagingException.class);
        when(exception.getMessagingErrorCode()).thenReturn(code);
        return exception;
    }
}
