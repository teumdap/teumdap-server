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
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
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

    private static final ZoneId KOREA_ZONE = ZoneId.of("Asia/Seoul");

    private final FirebaseMessaging messaging;

    public Result send(WebPushDelivery delivery) {
        Notification notification = delivery.getNotification();
        WebpushConfig.Builder webPush = WebpushConfig.builder();
        if (notification.getType() == Notification.Type.SIGNUP_BONUS_EXPIRING) {
            Integer daysUntilExpiry = notification.getDaysUntilExpiry();
            if (daysUntilExpiry == null || daysUntilExpiry <= 0) {
                return new Result(WebPushDeliveryStatus.SKIPPED, null);
            }
            Instant pushExpiresAt = notification.getPushExpiresAt();
            if (pushExpiresAt == null) {
                pushExpiresAt = legacyReminderDeadline(notification.getCreatedAt(), daysUntilExpiry);
            }
            long remainingSeconds = Duration.between(Instant.now(), pushExpiresAt).toSeconds();
            if (remainingSeconds <= 0) {
                return new Result(WebPushDeliveryStatus.SKIPPED, null);
            }
            webPush.putHeader("TTL", Long.toString(remainingSeconds));
        }

        String notificationId = notification.getId().toString();
        PushCopy copy = copyFor(notification);
        Message message = Message.builder()
                .setFid(delivery.getFid())
                .putData("notificationId", notificationId)
                .putData("type", notification.getType().name())
                .setWebpushConfig(webPush.setNotification(WebpushNotification.builder()
                                .setTitle(copy.title())
                                .setBody(copy.body())
                                .setTag(notificationId)
                                .setRenotify(false)
                                .build())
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

    private static Instant legacyReminderDeadline(Instant createdAt, int daysUntilExpiry) {
        Instant earliestBonusExpiry = createdAt.atZone(KOREA_ZONE).toLocalDate().plusDays(daysUntilExpiry)
                .atStartOfDay(KOREA_ZONE).toInstant();
        Instant maxPushExpiry = createdAt.plus(Duration.ofDays(1));
        return earliestBonusExpiry.isBefore(maxPushExpiry) ? earliestBonusExpiry : maxPushExpiry;
    }

    private static PushCopy copyFor(Notification notification) {
        return switch (notification.getType()) {
            case NEW_SURVEY_RESPONSE -> new PushCopy("새 응답이 도착했어요", "설문에 응답 1건이 들어왔어요.");
            case SURVEY_GOAL_REACHED -> new PushCopy("모집이 완료됐어요", "목표 인원이 모두 채워져 설문이 마감됐어요.");
            case REPORT_ACCEPTED -> new PushCopy("신고 처리 결과가 나왔어요 🚨", "신고가 인정되어 도움 시간이 돌아왔어요.");
            case REPORT_REJECTED -> new PushCopy("신고 처리 결과가 나왔어요 🚨", "신고가 반려됐어요.");
            case REPORT_CANCELED -> new PushCopy("신고가 취소됐어요 🚨", "응답자의 이의 제기가 인정돼 돌려받은 시간이 차감됐어요.");
            case RESPONSE_RECLAIMED -> new PushCopy("도움 시간이 회수됐어요 🚨", "신고 처리로 응답 1건의 도움 시간이 회수됐어요.");
            case SIGNUP_BONUS_EXPIRING -> new PushCopy("신규 가입 혜택이 곧 끝나요",
                    "남은 혜택 시간이 %d일 뒤에 사라져요.".formatted(notification.getDaysUntilExpiry()));
        };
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

    private record PushCopy(String title, String body) {
    }
}
