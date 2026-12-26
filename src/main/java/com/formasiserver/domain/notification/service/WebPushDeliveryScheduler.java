package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.entity.WebPushDelivery;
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
        for (WebPushDelivery delivery : deliveries.findPending(BATCH_SIZE)) {
            if (deliveries.beginAttempt(delivery.getId())) {
                deliveries.finishAttempt(delivery, sender.send(delivery));
            }
        }
    }
}
