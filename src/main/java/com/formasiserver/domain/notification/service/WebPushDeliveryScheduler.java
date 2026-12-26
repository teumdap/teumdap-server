package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.entity.WebPushDelivery;
import com.formasiserver.domain.notification.entity.WebPushDeliveryStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "notification.web-push.enabled", havingValue = "true")
public class WebPushDeliveryScheduler {

    private static final int BATCH_SIZE = 10;

    private final WebPushDeliveryService deliveries;
    private final FirebaseWebPushSender sender;

    @Scheduled(fixedDelayString = "${notification.web-push.poll-interval}",
            initialDelayString = "${notification.web-push.poll-interval}",
            scheduler = "webPushTaskScheduler")
    public void sendPending() {
        for (int i = 0; i < BATCH_SIZE; i++) {
            WebPushDelivery delivery = deliveries.claimNext().orElse(null);
            if (delivery == null) {
                return;
            }
            if (delivery.getStatus() == WebPushDeliveryStatus.ATTEMPTED) {
                deliveries.finishAttempt(delivery, sender.send(delivery));
            }
        }
    }
}
