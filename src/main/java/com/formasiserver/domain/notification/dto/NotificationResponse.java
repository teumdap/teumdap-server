package com.formasiserver.domain.notification.dto;

import com.formasiserver.domain.notification.entity.Notification;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record NotificationResponse(
        long notificationId,
        Notification.Type type,
        long surveyId,
        String surveyTitle,
        Instant createdAt,
        @Nullable Instant readAt
) {
    public static NotificationResponse from(Notification notification) {
        return new NotificationResponse(notification.getId(), notification.getType(), notification.getSurveyId(),
                notification.getSurveyTitle(), notification.getCreatedAt(), notification.getReadAt());
    }
}
