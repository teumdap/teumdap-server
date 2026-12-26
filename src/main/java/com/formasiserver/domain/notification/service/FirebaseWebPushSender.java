package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.entity.Notification;
import com.formasiserver.domain.notification.entity.WebPushDelivery;
import com.formasiserver.domain.notification.entity.WebPushDeliveryStatus;
import com.google.firebase.ErrorCode;
import com.google.firebase.IncomingHttpResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.WebpushConfig;
import com.google.firebase.messaging.WebpushNotification;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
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

    public Result send(WebPushDelivery delivery) {
        Notification notification = delivery.getNotification();
        String body = switch (notification.getType()) {
            case NEW_SURVEY_RESPONSE -> "설문에 새 응답이 도착했어요.";
            case SURVEY_GOAL_REACHED -> "설문 응답자 모집이 완료됐어요.";
            case REPORT_ACCEPTED -> "신고가 인정되어 도움 시간을 돌려드렸어요.";
            case REPORT_REJECTED -> "신고가 반려됐어요.";
            case REPORT_CANCELED -> "신고가 취소되어 돌려받은 도움 시간이 차감됐어요.";
            case RESPONSE_RECLAIMED -> "설문 응답으로 받은 도움 시간이 회수됐어요.";
            case SIGNUP_BONUS_EXPIRING -> "신규 가입 혜택으로 받은 도움 시간이 곧 사라져요.";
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
            return new Result(WebPushDeliveryStatus.SENT, null);
        } catch (FirebaseMessagingException exception) {
            if (exception.getMessagingErrorCode() == MessagingErrorCode.UNREGISTERED) {
                return new Result(WebPushDeliveryStatus.INVALID_REGISTRATION, null);
            }
            log.warn("FCM 발송 실패 deliveryId={} code={} messagingCode={}",
                    delivery.getId(), exception.getErrorCode(), exception.getMessagingErrorCode());
            if (isRetryable(exception)) {
                return new Result(WebPushDeliveryStatus.PENDING, retryNotBefore(exception.getHttpResponse()));
            }
            return new Result(WebPushDeliveryStatus.FAILED, null);
        }
    }

    private static boolean isRetryable(FirebaseMessagingException exception) {
        MessagingErrorCode messagingCode = exception.getMessagingErrorCode();
        if (messagingCode != null) {
            return switch (messagingCode) {
                case INTERNAL, UNAVAILABLE, QUOTA_EXCEEDED -> true;
                default -> false;
            };
        }
        ErrorCode code = exception.getErrorCode();
        return code == ErrorCode.INTERNAL || code == ErrorCode.UNAVAILABLE
                || code == ErrorCode.RESOURCE_EXHAUSTED || code == ErrorCode.DEADLINE_EXCEEDED;
    }

    private static Instant retryNotBefore(IncomingHttpResponse response) {
        Instant now = Instant.now();
        if (response == null) {
            return now;
        }
        for (var header : response.getHeaders().entrySet()) {
            if ("Retry-After".equalsIgnoreCase(header.getKey())) {
                Object value = header.getValue();
                if (value instanceof List<?> values && !values.isEmpty()) {
                    value = values.getFirst();
                }
                if (value instanceof String text) {
                    return parseRetryAfter(text.strip(), now);
                }
            }
        }
        return now;
    }

    private static Instant parseRetryAfter(String value, Instant now) {
        try {
            return now.plusSeconds(Integer.parseInt(value));
        } catch (NumberFormatException ignored) {
            try {
                return ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            } catch (DateTimeParseException invalidHeader) {
                return now;
            }
        }
    }

    public record Result(WebPushDeliveryStatus status, Instant retryNotBefore) {
    }
}
