package com.formasiserver.domain.notification.entity;

import com.formasiserver.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification extends BaseTimeEntity {

    @Id
    private Long id;

    @Column(nullable = false)
    private UUID recipientId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private Type type;

    @Nullable
    @Column(name = "survey_id")
    private Long surveyId;

    @Nullable
    @Column(length = 100)
    private String surveyTitle;

    @Nullable
    private Long responseId;

    @Nullable
    private Long reportId;

    @Nullable
    private Integer daysUntilExpiry;

    @Nullable
    private Instant pushExpiresAt;

    @Nullable
    @Enumerated(EnumType.STRING)
    @Column(length = 30)
    private WebPushSuppressionReason pushSuppressionReason;

    @Nullable
    private Instant readAt;

    public enum Type {
        NEW_SURVEY_RESPONSE,
        SURVEY_GOAL_REACHED,
        REPORT_ACCEPTED,
        REPORT_REJECTED,
        REPORT_CANCELED,
        RESPONSE_RECLAIMED,
        SIGNUP_BONUS_EXPIRING
    }
}
