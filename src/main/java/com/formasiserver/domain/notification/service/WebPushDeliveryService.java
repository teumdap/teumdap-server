package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.entity.WebPushDelivery;
import com.formasiserver.domain.notification.entity.WebPushDeliveryStatus;
import com.formasiserver.domain.notification.repository.WebPushDeliveryRepository;
import com.formasiserver.domain.notification.repository.WebPushRegistrationRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WebPushDeliveryService {

    private final WebPushDeliveryRepository repository;
    private final WebPushRegistrationRepository registrations;

    @Transactional(readOnly = true)
    public List<WebPushDelivery> findPending(int size) {
        return repository.findByStatusOrderById(WebPushDeliveryStatus.PENDING, Limit.of(size));
    }

    @Transactional
    public boolean beginAttempt(long id) {
        Instant now = Instant.now();
        if (repository.beginAttempt(id, now) == 1) {
            return true;
        }
        repository.updateStatus(id, WebPushDeliveryStatus.PENDING, WebPushDeliveryStatus.SKIPPED, now);
        return false;
    }

    @Transactional
    public void finishAttempt(WebPushDelivery delivery, WebPushDeliveryStatus result) {
        Instant now = Instant.now();
        if (result == WebPushDeliveryStatus.INVALID_REGISTRATION) {
            registrations.disable(delivery.getFid(), delivery.getNotification().getRecipientId(),
                    delivery.getRegistrationUpdatedAt(), now);
        }
        repository.updateStatus(delivery.getId(), WebPushDeliveryStatus.ATTEMPTED, result, now);
    }

    @Transactional
    public void skipPending(UUID recipientId) {
        repository.skipPending(recipientId, Instant.now());
    }
}
