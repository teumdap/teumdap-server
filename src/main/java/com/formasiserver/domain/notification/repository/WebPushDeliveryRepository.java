package com.formasiserver.domain.notification.repository;

import com.formasiserver.domain.notification.entity.WebPushDelivery;
import com.formasiserver.domain.notification.entity.WebPushDeliveryStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface WebPushDeliveryRepository extends Repository<WebPushDelivery, Long> {

    @Modifying
    @Query(value = """
            INSERT INTO web_push_delivery (notification_id, fid, registration_updated_at,
                notification_settings_revision, status, created_at, updated_at)
            VALUES (:notificationId, :fid, :registrationUpdatedAt, :notificationSettingsRevision,
                'PENDING', :createdAt, :createdAt)
            """, nativeQuery = true)
    void enqueue(long notificationId, String fid, Instant registrationUpdatedAt,
            long notificationSettingsRevision, Instant createdAt);

    @Query(value = """
            SELECT d.* FROM web_push_delivery d
            WHERE (d.status = 'PENDING' OR (d.status = 'ATTEMPTED' AND d.available_at IS NOT NULL))
                AND COALESCE(d.available_at, d.created_at) <= :now
            ORDER BY COALESCE(d.available_at, d.created_at), d.id
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<WebPushDelivery> lockNextDue(Instant now);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM web_push_delivery d
                JOIN notification n ON n.id = d.notification_id
                JOIN users u ON u.user_id = n.recipient_id
                JOIN web_push_registration r ON r.fid = d.fid AND r.user_id = n.recipient_id
                WHERE d.id = :id AND u.notification_enabled AND u.status = 'ACTIVE'
                    AND u.notification_settings_revision = d.notification_settings_revision
                    AND r.disabled_at IS NULL AND r.updated_at = d.registration_updated_at
            )
            """, nativeQuery = true)
    boolean isEligible(long id);

    @Modifying
    @Query("""
            UPDATE WebPushDelivery d SET d.status = :status, d.availableAt = :availableAt, d.updatedAt = :now
            WHERE d.id = :id AND d.status = 'ATTEMPTED' AND d.attemptCount = :attemptCount
            """)
    int finishAttempt(long id, int attemptCount, WebPushDeliveryStatus status, Instant availableAt, Instant now);

    @Modifying
    @Query(value = """
            UPDATE web_push_delivery d SET status = 'SKIPPED', available_at = NULL, updated_at = :now
            FROM notification n
            WHERE d.notification_id = n.id AND n.recipient_id = :recipientId AND d.status = 'PENDING'
            """, nativeQuery = true)
    void skipPending(UUID recipientId, Instant now);
}
