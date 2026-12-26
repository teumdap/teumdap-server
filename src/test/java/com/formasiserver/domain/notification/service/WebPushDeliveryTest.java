package com.formasiserver.domain.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.formasiserver.domain.notification.entity.WebPushDelivery;
import com.formasiserver.domain.notification.entity.WebPushDeliveryStatus;
import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.service.UserService;
import com.google.firebase.FirebaseApp;
import com.google.firebase.IncomingHttpResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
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
    @Autowired private WebPushDeliveryService deliveries;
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
        assertThat(suppressionReasons(owner)).containsExactly((String) null);
        when(messaging.send(any())).thenReturn("accepted");
        worker.sendPending();
        worker.sendPending();

        verify(messaging, times(2)).send(any());
        assertThat(statuses(owner)).containsExactly("SENT", "SENT");
    }

    @Test
    void rollsBackInboxAndDeliveryTogether() {
        UUID owner = member();
        UUID withoutBrowser = member();
        registrations.register(owner, FIRST_BROWSER);
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            record(owner, 1);
            record(withoutBrowser, 1);
            assertThat(statuses(owner)).containsExactly("PENDING");
            assertThat(suppressionReasons(withoutBrowser)).containsExactly("NO_ACTIVE_REGISTRATION");
            transaction.setRollbackOnly();
        });

        assertThat(statuses(owner)).isEmpty();
        assertThat(notifications.findPage(owner, null, 10).content()).isEmpty();
        assertThat(suppressionReasons(withoutBrowser)).isEmpty();
        worker.sendPending();
        verifyNoInteractions(messaging);
    }

    @Test
    void turnsOffPendingPushesWithoutRemovingInboxNotifications() {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        userService.updateNotificationSettings(owner, false);
        assertThat(statuses(owner)).containsExactly("PENDING");
        record(owner, 2);
        worker.sendPending();
        assertThat(statuses(owner)).containsExactly("SKIPPED");
        registrations.unregister(owner, FIRST_BROWSER);
        record(owner, 3);
        userService.updateNotificationSettings(owner, true);
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 2);
        record(owner, 3);
        worker.sendPending();

        verifyNoInteractions(messaging);
        assertThat(statuses(owner)).containsExactly("SKIPPED");
        assertThat(notifications.findPage(owner, null, 10).content()).hasSize(3);
        assertThat(suppressionReasons(owner)).containsExactly(null, "NOTIFICATIONS_DISABLED", "NOTIFICATIONS_DISABLED");
    }

    @Test
    void skipsAJobEnqueuedConcurrentlyWithTurningNotificationsOffAndOn() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);

        try (var tasks = Executors.newSingleThreadExecutor()) {
            CountDownLatch jobEnqueued = new CountDownLatch(1);
            CountDownLatch commitJob = new CountDownLatch(1);
            var recorded = tasks.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                record(owner, 1);
                jobEnqueued.countDown();
                await(commitJob);
            }));
            try {
                await(jobEnqueued);
                userService.updateNotificationSettings(owner, false);
                userService.updateNotificationSettings(owner, true);
            } finally {
                commitJob.countDown();
            }
            recorded.get(10, TimeUnit.SECONDS);
        }

        assertThat(statuses(owner)).containsExactly("PENDING");
        worker.sendPending();
        assertThat(statuses(owner)).containsExactly("SKIPPED");
        verifyNoInteractions(messaging);
    }

    @Test
    void recordsMissingActiveBrowsersWithoutEnqueuingOldNotificationsAfterRegistration() {
        UUID owner = member();
        record(owner, 1);
        registrations.register(owner, FIRST_BROWSER);
        jdbc.update("UPDATE web_push_registration SET disabled_at = now() WHERE user_id = ?", owner);
        record(owner, 2);

        assertThat(notifications.findPage(owner, null, 10).content()).hasSize(2);
        assertThat(suppressionReasons(owner)).containsExactly("NO_ACTIVE_REGISTRATION", "NO_ACTIVE_REGISTRATION");
        assertThat(statuses(owner)).isEmpty();

        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        record(owner, 2);
        worker.sendPending();
        verifyNoInteractions(messaging);
        assertThat(statuses(owner)).isEmpty();
        record(owner, 3);
        assertThat(statuses(owner)).containsExactly("PENDING");
        assertThat(suppressionReasons(owner)).containsExactly("NO_ACTIVE_REGISTRATION", "NO_ACTIVE_REGISTRATION", null);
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
    void disablesOnlyUnregisteredBrowsersAndDoesNotRetryPermanentErrors() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        registrations.register(owner, SECOND_BROWSER);
        record(owner, 2);
        FirebaseMessagingException unregistered = error(MessagingErrorCode.UNREGISTERED);
        FirebaseMessagingException invalid = error(MessagingErrorCode.INVALID_ARGUMENT);
        when(messaging.send(any())).thenThrow(unregistered, invalid).thenReturn("accepted");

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

    @Test
    void retriesOnlyTheFailedBrowserAfterFcmRetryAfter() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        registrations.register(owner, SECOND_BROWSER);
        record(owner, 1);
        FirebaseMessagingException unavailable = error(MessagingErrorCode.UNAVAILABLE);
        IncomingHttpResponse response = mock(IncomingHttpResponse.class);
        when(response.getHeaders()).thenReturn(Map.of("retry-after", List.of("180")));
        when(unavailable.getHttpResponse()).thenReturn(response);
        when(messaging.send(any())).thenThrow(unavailable).thenReturn("accepted");

        Instant before = Instant.now();
        worker.sendPending();
        worker.sendPending();

        verify(messaging, times(2)).send(any());
        assertThat(statuses(owner)).containsExactlyInAnyOrder("PENDING", "SENT");
        assertThat(availableAt()).isAfterOrEqualTo(before.plusSeconds(180));

        makeDue("PENDING");
        worker.sendPending();

        verify(messaging, times(3)).send(any());
        assertThat(statuses(owner)).containsOnly("SENT").hasSize(2);
        assertThat(attempts(owner)).containsExactlyInAnyOrder(1, 2);
    }

    @Test
    void usesExponentialBackoffAndStopsAfterFourAttempts() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        FirebaseMessagingException quotaExceeded = error(MessagingErrorCode.QUOTA_EXCEEDED);
        when(messaging.send(any())).thenThrow(quotaExceeded);

        for (long delay : List.of(60L, 120L, 240L)) {
            Instant before = Instant.now();
            worker.sendPending();
            assertThat(availableAt()).isAfterOrEqualTo(before.plusSeconds(delay));
            assertThat(availableAt()).isBeforeOrEqualTo(Instant.now().plusSeconds(delay + 15));
            makeDue("PENDING");
        }
        worker.sendPending();
        worker.sendPending();

        verify(messaging, times(4)).send(any());
        assertThat(statuses(owner)).containsExactly("FAILED");
        assertThat(attempts(owner)).containsExactly(4);
    }

    @Test
    void skipsRetriesAfterSettingsChangeOrLogout() throws Exception {
        UUID owner = member();
        UUID other = member();
        registrations.register(owner, FIRST_BROWSER);
        registrations.register(other, SECOND_BROWSER);
        record(owner, 1);
        record(other, 1);
        FirebaseMessagingException unavailable = error(MessagingErrorCode.UNAVAILABLE);
        when(messaging.send(any())).thenThrow(unavailable);
        worker.sendPending();
        userService.updateNotificationSettings(owner, false);
        userService.updateNotificationSettings(owner, true);
        registrations.unregister(other, SECOND_BROWSER);
        registrations.register(other, SECOND_BROWSER);
        worker.sendPending();
        assertThat(statuses(owner)).containsExactly("PENDING");
        assertThat(statuses(other)).containsExactly("PENDING");
        makeDue("PENDING");
        worker.sendPending();

        verify(messaging, times(2)).send(any());
        assertThat(statuses(owner)).containsExactly("SKIPPED");
        assertThat(statuses(other)).containsExactly("SKIPPED");
    }

    @Test
    void ignoresARetryReturnedAfterTheUserTurnedNotificationsOffAndOn() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        FirebaseMessagingException unavailable = error(MessagingErrorCode.UNAVAILABLE);
        when(messaging.send(any())).thenAnswer(invocation -> {
            userService.updateNotificationSettings(owner, false);
            userService.updateNotificationSettings(owner, true);
            throw unavailable;
        });

        worker.sendPending();
        makeDue("PENDING");
        worker.sendPending();

        verify(messaging).send(any());
        assertThat(statuses(owner)).containsExactly("SKIPPED");
    }

    @Test
    void recoversExpiredClaimsAndIgnoresLateResultsFromThePreviousAttempt() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        WebPushDelivery firstAttempt = deliveries.claimNext().orElseThrow();
        worker.sendPending();
        verifyNoInteractions(messaging);

        makeDue("ATTEMPTED");
        WebPushDelivery secondAttempt = deliveries.claimNext().orElseThrow();
        deliveries.finishAttempt(firstAttempt,
                new FirebaseWebPushSender.Result(WebPushDeliveryStatus.INVALID_REGISTRATION, null));
        assertThat(disabled(owner)).isEmpty();
        assertThat(statuses(owner)).containsExactly("ATTEMPTED");
        assertThat(secondAttempt.getAttemptCount()).isEqualTo(2);

        makeDue("ATTEMPTED");
        when(messaging.send(any())).thenReturn("accepted");
        worker.sendPending();
        verify(messaging).send(any());
        assertThat(statuses(owner)).containsExactly("SENT");
        assertThat(attempts(owner)).containsExactly(3);
    }

    @Test
    void closesTheExpiredFinalAttemptWithoutAnotherSend() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        for (int attempt = 1; attempt <= 4; attempt++) {
            assertThat(deliveries.claimNext().orElseThrow().getAttemptCount()).isEqualTo(attempt);
            makeDue("ATTEMPTED");
        }

        worker.sendPending();
        assertThat(statuses(owner)).containsExactly("FAILED");
        assertThat(attempts(owner)).containsExactly(4);
        verifyNoInteractions(messaging);
    }

    @Test
    void secondWorkerSkipsLockedAndClaimedJobs() throws Exception {
        UUID owner = member();
        registrations.register(owner, FIRST_BROWSER);
        record(owner, 1);
        record(owner, 2);

        try (var workers = Executors.newSingleThreadExecutor()) {
            CountDownLatch firstLocked = new CountDownLatch(1);
            CountDownLatch finishFirstClaim = new CountDownLatch(1);
            var first = workers.submit(() -> new TransactionTemplate(transactionManager).execute(transaction -> {
                WebPushDelivery claimed = deliveries.claimNext().orElseThrow();
                firstLocked.countDown();
                await(finishFirstClaim);
                return claimed;
            }));
            try {
                await(firstLocked);
                worker.sendPending();
                assertThat(statuses(owner)).containsExactly("PENDING", "SENT");
            } finally {
                finishFirstClaim.countDown();
            }
            WebPushDelivery claimed = first.get(10, TimeUnit.SECONDS);
            worker.sendPending();
            verify(messaging).send(any());
            assertThat(statuses(owner)).containsExactly("ATTEMPTED", "SENT");
            deliveries.finishAttempt(claimed, new FirebaseWebPushSender.Result(WebPushDeliveryStatus.SENT, null));
            assertThat(statuses(owner)).containsExactly("SENT", "SENT");
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private void makeDue(String status) {
        jdbc.update("""
                UPDATE web_push_delivery SET available_at = now() - interval '1 second'
                WHERE status = ? AND available_at IS NOT NULL
                """, status);
    }

    private Instant availableAt() {
        return jdbc.queryForObject("SELECT available_at FROM web_push_delivery WHERE status = 'PENDING'",
                (row, index) -> row.getObject(1, OffsetDateTime.class).toInstant());
    }

    private List<Integer> attempts(UUID userId) {
        return jdbc.queryForList("""
                SELECT d.attempt_count FROM web_push_delivery d JOIN notification n ON n.id = d.notification_id
                WHERE n.recipient_id = ? ORDER BY d.id
                """, Integer.class, userId);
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

    private List<String> suppressionReasons(UUID userId) {
        return jdbc.queryForList("""
                SELECT push_suppression_reason FROM notification WHERE recipient_id = ? ORDER BY id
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
