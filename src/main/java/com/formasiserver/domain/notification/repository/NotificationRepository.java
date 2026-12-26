package com.formasiserver.domain.notification.repository;

import com.formasiserver.domain.notification.entity.Notification;
import com.formasiserver.domain.notification.entity.WebPushSuppressionReason;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface NotificationRepository extends Repository<Notification, Long> {

    @Modifying
    @Query(value = """
            INSERT INTO notification (recipient_id, type, event_key, survey_id, survey_title,
                response_id, report_id, days_until_expiry, push_expires_at, created_at, updated_at)
            VALUES (:recipientId, :type, :eventKey, :surveyId, :surveyTitle,
                :responseId, :reportId, :daysUntilExpiry, :pushExpiresAt, :createdAt, :createdAt)
            ON CONFLICT (recipient_id, type, event_key) DO NOTHING
            """, nativeQuery = true)
    int insertOnce(UUID recipientId, String type, String eventKey, @Nullable Long surveyId, @Nullable String surveyTitle,
            @Nullable Long responseId, @Nullable Long reportId, @Nullable Integer daysUntilExpiry,
            @Nullable Instant pushExpiresAt, Instant createdAt);

    @Query(value = """
            SELECT n.id AS notificationId, u.notification_enabled AS notificationEnabled,
                u.status = 'ACTIVE' AS active, u.notification_settings_revision AS notificationSettingsRevision,
                r.fid AS fid, r.updated_at AS registrationUpdatedAt
            FROM notification n
            JOIN users u ON u.user_id = n.recipient_id
            LEFT JOIN web_push_registration r ON r.user_id = u.user_id AND r.disabled_at IS NULL
            WHERE n.recipient_id = :recipientId AND n.type = :type AND n.event_key = :eventKey
            """, nativeQuery = true)
    List<PushTarget> findPushTargets(UUID recipientId, String type, String eventKey);

    @Modifying
    @Query("UPDATE Notification n SET n.pushSuppressionReason = :reason WHERE n.id = :notificationId")
    void recordPushSuppression(long notificationId, WebPushSuppressionReason reason);

    Optional<Notification> findByIdAndRecipientIdAndCreatedAtGreaterThanEqual(long id, UUID recipientId, Instant cutoff);

    List<Notification> findByRecipientIdAndCreatedAtGreaterThanEqualOrderByCreatedAtDescIdDesc(
            UUID recipientId, Instant cutoff, Limit limit);

    @Query("""
            SELECT n FROM Notification n
            WHERE n.recipientId = :recipientId AND n.createdAt >= :cutoff
                AND (n.createdAt < :beforeTime OR (n.createdAt = :beforeTime AND n.id < :beforeId))
            ORDER BY n.createdAt DESC, n.id DESC
            """)
    List<Notification> findPageBefore(UUID recipientId, Instant cutoff, Instant beforeTime, long beforeId, Limit limit);

    boolean existsByRecipientIdAndCreatedAtGreaterThanEqualAndReadAtIsNull(UUID recipientId, Instant cutoff);

    @Modifying
    @Query("""
            UPDATE Notification n
            SET n.readAt = COALESCE(n.readAt, :now),
                n.updatedAt = CASE WHEN n.readAt IS NULL THEN :now ELSE n.updatedAt END
            WHERE n.id = :id AND n.recipientId = :recipientId AND n.createdAt >= :cutoff
            """)
    int markRead(long id, UUID recipientId, Instant cutoff, Instant now);

    @Modifying
    @Query("DELETE FROM Notification n WHERE n.createdAt < :cutoff")
    void deleteExpired(Instant cutoff);

    interface PushTarget {

        long getNotificationId();

        boolean isNotificationEnabled();

        boolean isActive();

        long getNotificationSettingsRevision();

        @Nullable String getFid();

        @Nullable Instant getRegistrationUpdatedAt();
    }
}
