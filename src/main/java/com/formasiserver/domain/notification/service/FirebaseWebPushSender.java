package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.entity.Notification;
import com.formasiserver.domain.notification.entity.WebPushDelivery;
import com.formasiserver.domain.notification.entity.WebPushDeliveryStatus;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.WebpushConfig;
import com.google.firebase.messaging.WebpushNotification;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "notification.web-push.enabled", havingValue = "true")
public class FirebaseWebPushSender {

    private final FirebaseMessaging messaging;

    public WebPushDeliveryStatus send(WebPushDelivery delivery) {
        Notification notification = delivery.getNotification();
        String body = switch (notification.getType()) {
            case NEW_SURVEY_RESPONSE -> "설문에 새 응답이 도착했어요.";
        };
        Message message = Message.builder()
                .setFid(delivery.getFid())
                .putData("notificationId", notification.getId().toString())
                .putData("type", notification.getType().name())
                .setWebpushConfig(WebpushConfig.builder()
                        .setNotification(new WebpushNotification("리서치 품앗이", body))
                        .build())
                .build();
        try {
            messaging.send(message);
            return WebPushDeliveryStatus.SENT;
        } catch (FirebaseMessagingException exception) {
            if (exception.getMessagingErrorCode() == MessagingErrorCode.UNREGISTERED) {
                return WebPushDeliveryStatus.INVALID_REGISTRATION;
            }
            log.warn("FCM 발송 실패 deliveryId={} code={} messagingCode={}",
                    delivery.getId(), exception.getErrorCode(), exception.getMessagingErrorCode());
            return WebPushDeliveryStatus.FAILED;
        }
    }
}
