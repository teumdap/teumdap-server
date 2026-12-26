package com.formasiserver.domain.helptime.repository;

import com.formasiserver.domain.helptime.entity.SignupBonus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SignupBonusRepository extends JpaRepository<SignupBonus, Long> {

    Optional<SignupBonus> findByUser_UserId(UUID userId);

    boolean existsByUser_UserId(UUID userId);

    @Query("""
            select bonus.user.userId from SignupBonus bonus
            where bonus.reclaimedAt is null and bonus.expiresAt <= :now
            """)
    List<UUID> findExpiredUserIds(@Param("now") Instant now);

    @Query("""
            select bonus.id as bonusId, bonus.user.userId as userId, bonus.expiresAt as expiresAt
            from SignupBonus bonus
            join TimeAccount account on account.user = bonus.user
            where bonus.reclaimedAt is null and bonus.grantedAt <= :now
                and bonus.expiresAt >= :fromInclusive and bonus.expiresAt < :toExclusive
                and bonus.user.status = 'ACTIVE' and account.bonusBalance > 0
            """)
    List<ExpiryReminderRecipient> findExpiryReminderRecipients(Instant now, Instant fromInclusive, Instant toExclusive);

    interface ExpiryReminderRecipient {

        long getBonusId();

        UUID getUserId();

        Instant getExpiresAt();
    }
}
