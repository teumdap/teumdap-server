package com.formasiserver.domain.admin.repository;

import static com.formasiserver.domain.survey.repository.SurveyRepository.RECRUITMENT_TARGET;

import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.entity.UserStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

public interface AdminUserProgressRepository extends Repository<User, UUID> {

    String CONFIRMED_RESPONSE = "r.status = CONFIRMED and r.survey.surveyType <> SIGNUP_BENEFIT";

    @Query("""
            select u.userId as userId, u.status as status, u.nickname as nickname,
                u.createdAt as signedUpAt, profile.createdAt as profileCreatedAt, bonus.grantedAt as bonusGrantedAt,
                bonus.expiresAt as bonusExpiresAt, bonus.reclaimedAt as bonusReclaimedAt,
                coalesce(account.balance + account.bonusBalance, 0L) as balanceMinutes,
                coalesce(account.bonusBalance, 0) as bonusBalanceMinutes
            from User u
            left join UserProfile profile on profile.user = u
            left join SignupBonus bonus on bonus.user = u
            left join TimeAccount account on account.user = u
            where u.status in (PENDING, ACTIVE, SUSPENDED) and u.role in (USER, ADMIN)
                and (:keyword = '' or locate(lower(:keyword), lower(u.nickname)) > 0)
                and (:blockedOnly = false or profile.createdAt is null
                    or bonus.grantedAt is null
                    or not exists (
                        select 1 from SurveyResponse r
                        where r.user = u and r.submittedAt is not null and
            """ + CONFIRMED_RESPONSE + """
                    )
                    or not exists (
                        select 1 from Survey s
                        where s.user = u and s.surveyType = GENERAL and s.initialTargetCount > 0
                            and (select count(r.id) from SurveyResponse r
                                where r.survey = s and r.status = CONFIRMED and r.submittedAt is not null)
                                >=
            """ + RECRUITMENT_TARGET + """
                    )
                )
            order by u.createdAt desc, u.userId asc
            """)
    Slice<UserProgressRow> findUsers(@Param("keyword") String keyword, @Param("blockedOnly") boolean blockedOnly,
            Pageable pageable);

    @Query("""
            select r.user.userId as userId,
                min(r.submittedAt) filter (where
            """ + CONFIRMED_RESPONSE + """
                ) as firstConfirmedAt,
                count(r.id) filter (where
            """ + CONFIRMED_RESPONSE + """
                ) as confirmedCount,
                greatest(max(r.startedAt), max(r.submittedAt)) as lastResponseActivityAt
            from SurveyResponse r
            where r.user.userId in :userIds
            group by r.user.userId
            """)
    List<ResponseProgress> findResponseProgress(@Param("userIds") List<UUID> userIds);

    @Query("""
            select account.user.userId as userId, max(movement.createdAt) as lastMovementAt
            from TimeTransaction movement
            join movement.account account
            where account.user.userId in :userIds
                and movement.transfer.type in ('SURVEY_TARGET_INCREASED', 'SURVEY_CLOSE_REFUND')
            group by account.user.userId
            """)
    List<TimeActivity> findTimeActivity(@Param("userIds") List<UUID> userIds);

    interface UserProgressRow {
        UUID getUserId();
        UserStatus getStatus();
        @Nullable String getNickname();
        Instant getSignedUpAt();
        @Nullable Instant getProfileCreatedAt();
        @Nullable Instant getBonusGrantedAt();
        @Nullable Instant getBonusExpiresAt();
        @Nullable Instant getBonusReclaimedAt();
        long getBalanceMinutes();
        int getBonusBalanceMinutes();
    }

    interface ResponseProgress {
        UUID getUserId();
        @Nullable Instant getFirstConfirmedAt();
        long getConfirmedCount();
        Instant getLastResponseActivityAt();
    }

    interface TimeActivity {
        UUID getUserId();
        Instant getLastMovementAt();
    }
}
