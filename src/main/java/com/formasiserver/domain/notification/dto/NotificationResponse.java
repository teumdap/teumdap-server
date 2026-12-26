package com.formasiserver.domain.notification.dto;

import com.formasiserver.domain.notification.entity.Notification;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record NotificationResponse(
        long notificationId,
        Notification.Type type,
        @Nullable Long surveyId,
        @Nullable String surveyTitle,
        @Schema(description = "등록자용 신고 상세를 조회할 때 사용할 응답 ID")
        @Nullable Long responseId,
        @Schema(description = "응답자용 회수 상세를 조회할 때 사용할 신고 ID")
        @Nullable Long reportId,
        @Schema(description = "가입 혜택 만료 알림이 생성될 당시 만료일까지 남은 한국시간 기준 일수")
        @Nullable Integer daysUntilExpiry,
        Instant createdAt,
        @Nullable Instant readAt
) {
    public static NotificationResponse from(Notification notification) {
        return new NotificationResponse(notification.getId(), notification.getType(), notification.getSurveyId(),
                notification.getSurveyTitle(), notification.getResponseId(), notification.getReportId(),
                notification.getDaysUntilExpiry(), notification.getCreatedAt(), notification.getReadAt());
    }
}
