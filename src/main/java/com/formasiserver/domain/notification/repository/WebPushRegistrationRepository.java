package com.formasiserver.domain.notification.repository;

import com.formasiserver.domain.notification.entity.WebPushRegistration;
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
                updated_at = GREATEST(web_push_registration.updated_at, EXCLUDED.updated_at)
            """, nativeQuery = true)
    void register(String fid, UUID userId);

    @Modifying
    @Query("DELETE FROM WebPushRegistration r WHERE r.fid = :fid AND r.userId = :userId")
    void unregister(String fid, UUID userId);
}
