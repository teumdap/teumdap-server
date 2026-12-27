package com.formasiserver.domain.user.repository;

import com.formasiserver.domain.user.entity.ProfileChangeLog;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ProfileChangeLogRepository extends JpaRepository<ProfileChangeLog, Long> {

    @Modifying
    @Query("delete from ProfileChangeLog l where l.user.userId = :userId")
    void deleteByUserId(UUID userId);
}
