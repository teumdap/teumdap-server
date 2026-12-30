package com.formasiserver.domain.user.repository;

import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.entity.UserRole;
import com.formasiserver.domain.user.entity.UserStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByKakaoId(String kakaoId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from User u where u.kakaoId = :kakaoId")
    Optional<User> findByKakaoIdForUpdate(@Param("kakaoId") String kakaoId);

    @Query("select u from User u where u.role = BONUS_ISSUER")
    Optional<User> findBonusIssuer();

    @Query("""
            select u.userId as userId, u.nickname as nickname from User u
            where u.role = ADMIN and u.status = ACTIVE
            order by u.userId
            """)
    List<AdminAccount> findActiveAdminAccounts();

    interface AdminAccount {
        UUID getUserId();

        @Nullable String getNickname();
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findByUserId(UUID userId);

    @Query("""
            select u.kakaoId as kakaoId, u.role as role, u.status as status
            from User u where u.userId = :userId
            """)
    Optional<KakaoWithdrawalTarget> findKakaoWithdrawalTarget(@Param("userId") UUID userId);

    interface KakaoWithdrawalTarget {
        String getKakaoId();

        UserRole getRole();

        UserStatus getStatus();
    }

    @Modifying
    @Query("""
            update User u
            set u.nickname = :nickname, u.birthDate = :birthDate, u.status = ACTIVE, u.updatedAt = :updatedAt
            where u.userId = :userId and u.status = PENDING
            """)
    int activateOnboarding(@Param("userId") UUID userId, @Param("nickname") String nickname,
            @Param("birthDate") LocalDate birthDate, @Param("updatedAt") Instant updatedAt);

    @Query(value = """
            SELECT EXISTS (
                SELECT 1 FROM users
                WHERE lower(nickname COLLATE "C") = lower(CAST(:nickname AS text) COLLATE "C")
            )
            """, nativeQuery = true)
    boolean existsByNicknameIgnoringCase(@Param("nickname") String nickname);
}
