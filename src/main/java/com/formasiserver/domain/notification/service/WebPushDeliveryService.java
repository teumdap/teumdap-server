package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.entity.WebPushDelivery;
import com.formasiserver.domain.notification.entity.WebPushDeliveryStatus;
import com.formasiserver.domain.notification.repository.WebPushDeliveryRepository;
import com.formasiserver.domain.notification.repository.WebPushRegistrationRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.hibernate.Hibernate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WebPushDeliveryService {

    private static final List<Duration> RETRY_DELAYS =
            List.of(Duration.ofMinutes(1), Duration.ofMinutes(2), Duration.ofMinutes(4));
    private static final int MAX_ATTEMPTS = RETRY_DELAYS.size() + 1;
    private static final Duration LEASE_DURATION = Duration.ofMinutes(5);
    private static final int RETRY_JITTER_SECONDS = 15;

    private final WebPushDeliveryRepository repository;
    private final WebPushRegistrationRepository registrations;

    @Transactional
    public Optional<WebPushDelivery> claimNext() {
        return repository.lockNextDue(Instant.now()).map(delivery -> {
            if (delivery.getAttemptCount() >= MAX_ATTEMPTS) {
                delivery.close(WebPushDeliveryStatus.FAILED);
            } else if (!repository.isEligible(delivery.getId())) {
                delivery.close(WebPushDeliveryStatus.SKIPPED);
            } else {
                Hibernate.initialize(delivery.getNotification());
                delivery.beginAttempt(Instant.now().plus(LEASE_DURATION));
            }
            return delivery;
        });
    }

    @Transactional
    public void finishAttempt(WebPushDelivery delivery, FirebaseWebPushSender.Result result) {
        Instant now = Instant.now();
        WebPushDeliveryStatus status = result.status();
        Instant availableAt = null;
        if (status == WebPushDeliveryStatus.PENDING) {
            if (delivery.getAttemptCount() >= MAX_ATTEMPTS) {
                status = WebPushDeliveryStatus.FAILED;
            } else {
                Instant backoff = now.plus(RETRY_DELAYS.get(delivery.getAttemptCount() - 1));
                Instant retryAt = result.retryNotBefore().isAfter(backoff) ? result.retryNotBefore() : backoff;
                availableAt = retryAt.plusSeconds(ThreadLocalRandom.current().nextInt(RETRY_JITTER_SECONDS + 1));
            }
        }
        int updated = repository.finishAttempt(delivery.getId(), delivery.getAttemptCount(), status, availableAt, now);
        if (updated == 1 && status == WebPushDeliveryStatus.INVALID_REGISTRATION) {
            registrations.disable(delivery.getFid(), delivery.getNotification().getRecipientId(),
                    delivery.getRegistrationUpdatedAt(), now);
        }
    }

    @Transactional
    public void skipPending(UUID recipientId) {
        repository.skipPending(recipientId, Instant.now());
    }
}
