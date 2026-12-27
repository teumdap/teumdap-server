package com.formasiserver.domain.notification.repository;

import com.formasiserver.domain.notification.entity.WebPushRegistration;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface WebPushRegistrationRepository extends Repository<WebPushRegistration, String> {

    @Modifying
    @Query(value = """
            INSERT INTO web_push_registration (fid, user_id, created_at, updated_at)
            VALUES (:fid, :userId, statement_timestamp(), statement_timestamp())
            ON CONFLICT (fid) DO UPDATE
            SET user_id = EXCLUDED.user_id,
                disabled_at = NULL,
                updated_at = GREATEST(web_push_registration.updated_at + INTERVAL '1 microsecond',
                    clock_timestamp())
            WHERE web_push_registration.user_id <> EXCLUDED.user_id
                OR web_push_registration.disabled_at IS NOT NULL
            """, nativeQuery = true)
    void register(String fid, UUID userId);

    @Modifying
    @Query("DELETE FROM WebPushRegistration r WHERE r.fid = :fid AND r.userId = :userId")
    void unregister(String fid, UUID userId);

    @Modifying
    @Query("DELETE FROM WebPushRegistration r WHERE r.userId = :userId")
    void unregisterAll(UUID userId);

    @Modifying
    @Query("""
            UPDATE WebPushRegistration r SET r.disabledAt = :now
            WHERE r.fid = :fid AND r.userId = :userId AND r.updatedAt = :registrationUpdatedAt
                AND r.disabledAt IS NULL
            """)
    void disable(String fid, UUID userId, Instant registrationUpdatedAt, Instant now);
}
