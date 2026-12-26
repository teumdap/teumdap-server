package com.formasiserver.domain.notification.repository;

import com.formasiserver.domain.notification.entity.WebPushDelivery;
import com.formasiserver.domain.notification.entity.WebPushDeliveryStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface WebPushDeliveryRepository extends Repository<WebPushDelivery, Long> {

    @Modifying
    @Query(value = """
            INSERT INTO web_push_delivery (notification_id, fid, registration_updated_at,
                notification_settings_revision, status, created_at, updated_at)
            SELECT n.id, r.fid, r.updated_at, u.notification_settings_revision, 'PENDING', n.created_at, n.created_at
            FROM notification n
            JOIN users u ON u.user_id = n.recipient_id
            JOIN web_push_registration r ON r.user_id = n.recipient_id
            WHERE n.recipient_id = :recipientId AND n.type = :type AND n.event_key = :eventKey
                AND u.notification_enabled AND u.status = 'ACTIVE' AND r.disabled_at IS NULL
            """, nativeQuery = true)
    void enqueueForNotification(UUID recipientId, String type, String eventKey);

    @EntityGraph(attributePaths = "notification")
    List<WebPushDelivery> findByStatusOrderById(WebPushDeliveryStatus status, Limit limit);

    @Modifying
    @Query(value = """
            UPDATE web_push_delivery d SET status = 'ATTEMPTED', updated_at = :now
            FROM notification n, users u, web_push_registration r
            WHERE d.id = :id AND d.status = 'PENDING' AND n.id = d.notification_id
                AND u.user_id = n.recipient_id AND u.notification_enabled AND u.status = 'ACTIVE'
                AND u.notification_settings_revision = d.notification_settings_revision
                AND r.fid = d.fid AND r.user_id = n.recipient_id AND r.disabled_at IS NULL
                AND r.updated_at = d.registration_updated_at
            """, nativeQuery = true)
    int beginAttempt(long id, Instant now);

    @Modifying
    @Query("""
            UPDATE WebPushDelivery d SET d.status = :status, d.updatedAt = :now
            WHERE d.id = :id AND d.status = :previousStatus
            """)
    void updateStatus(long id, WebPushDeliveryStatus previousStatus, WebPushDeliveryStatus status, Instant now);

    @Modifying(flushAutomatically = true)
    @Query(value = """
            UPDATE web_push_delivery d SET status = 'SKIPPED', updated_at = :now
            FROM notification n
            WHERE d.notification_id = n.id AND n.recipient_id = :recipientId AND d.status = 'PENDING'
            """, nativeQuery = true)
    void skipPending(UUID recipientId, Instant now);
}
