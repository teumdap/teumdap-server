package com.formasiserver.domain.survey.repository;

import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyStatus;
import com.formasiserver.domain.survey.entity.SurveyType;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SurveyRepository extends JpaRepository<Survey, Long>, SurveyQueryRepository {

    String RECRUITMENT_TARGET = "ceiling(s.initialTargetCount * 0.9BD)";

    // PostgreSQL requires parentheses around the filtered aggregate before subscripting it.
    String RECRUITMENT_REACHED_AT = """
            cast(sql('(?)[?]', array_agg(r.submittedAt) within group (order by r.submittedAt)
                filter (where r.status = CONFIRMED and r.submittedAt is not null),
                cast(""" + RECRUITMENT_TARGET + " as Integer)) as Instant)";

    @Query("""
            select s from Survey s
            where s.surveyType = SIGNUP_BENEFIT and s.status = OPEN and s.user.userId <> :userId
            order by s.createdAt desc, s.id desc
            """)
    List<Survey> findOpenSignupBenefitSurveys(@Param("userId") UUID userId);

    @Query("""
            select s from Survey s
            where s.user.userId = :ownerId and s.surveyType in (SIGNUP_BENEFIT, CIRCULATION_SEED)
                and (:keyword = '' or locate(lower(:keyword), lower(s.title)) > 0)
            order by s.createdAt desc, s.id desc
            """)
    Slice<Survey> findSeedSurveys(@Param("ownerId") UUID ownerId, @Param("keyword") String keyword, Pageable pageable);

    @Query("""
            select s.id as surveyId, s.title as title, s.surveyType as surveyType, s.durationMinutes as durationMinutes,
                case when u.status = WITHDRAWN then :withdrawnDisplayName else u.nickname end as registrantNickname,
                function('avg' as BigDecimal, coalesce(r.actualDurationSeconds,
                    timestampdiff(nanosecond, r.startedAt, r.submittedAt) / 1000000000.0BD)) as actualSeconds,
                count(r.perceivedDuration) as perceivedCount,
                count(case when r.perceivedDuration = MUCH_LONGER then 1 end) as muchLonger,
                count(case when r.perceivedDuration = SLIGHTLY_LONGER then 1 end) as slightlyLonger,
                count(case when r.perceivedDuration = ABOUT_THE_SAME then 1 end) as aboutTheSame,
                count(case when r.perceivedDuration = SLIGHTLY_SHORTER then 1 end) as slightlyShorter,
                count(case when r.perceivedDuration = MUCH_SHORTER then 1 end) as muchShorter,
                count(case when r.perceivedDuration = UNSURE then 1 end) as unsure
            from Survey s
            join s.user u
            left join SurveyResponse r on r.survey = s and r.status = CONFIRMED
            where :keyword = '' or locate(lower(:keyword), lower(s.title)) > 0
                or locate(lower(:keyword),
                    lower(case when u.status = WITHDRAWN then :withdrawnDisplayName else u.nickname end)) > 0
            group by s.id, u.userId
            having :longOnly = false or (count(r.perceivedDuration) > 0
                and count(case when r.perceivedDuration in (MUCH_LONGER, SLIGHTLY_LONGER) then 1 end) * 10
                    >= count(r.perceivedDuration) * 3)
            order by s.createdAt desc, s.id desc
            """)
    Slice<DurationStats> findDurationStats(@Param("keyword") String keyword, @Param("longOnly") boolean longOnly,
            @Param("withdrawnDisplayName") String withdrawnDisplayName, Pageable pageable);

    interface DurationStats {
        long getSurveyId();
        String getTitle();
        SurveyType getSurveyType();
        @Nullable String getRegistrantNickname();
        int getDurationMinutes();
        @Nullable BigDecimal getActualSeconds();
        long getPerceivedCount();
        long getMuchLonger();
        long getSlightlyLonger();
        long getAboutTheSame();
        long getSlightlyShorter();
        long getMuchShorter();
        long getUnsure();
    }

    @Query("""
            select s.id as surveyId, s.title as title, s.externalUrl as externalUrl, s.createdAt as createdAt,
                case when u.status = WITHDRAWN then :withdrawnDisplayName else u.nickname end as registrantNickname,
                s.status as status, s.durationMinutes as durationMinutes, s.initialTargetCount as initialTargetCount,
                s.targetCount as targetCount, s.closedAt as closedAt, s.rewardDescription as rewardDescription,
                s.minAge as minAge, s.maxAge as maxAge, s.targetDescription as targetDescription
            from Survey s
            join s.user u
            where s.surveyType = GENERAL and (:keyword = '' or locate(lower(:keyword), lower(s.title)) > 0
                or locate(lower(:keyword),
                    lower(case when u.status = WITHDRAWN then :withdrawnDisplayName else u.nickname end)) > 0)
                and (:missedOnly = false or (s.createdAt <= :sevenDaysAgo and s.initialTargetCount is not null
                    and (select count(r.id) from SurveyResponse r
                        where r.survey = s and r.status = CONFIRMED
                            and timestampdiff(nanosecond, s.createdAt, r.submittedAt) <= :periodNanos)
                        < ceiling(s.initialTargetCount * 0.9BD)))
            order by s.createdAt desc, s.id desc
            """)
    Slice<RecruitmentRow> findRecruitmentRows(@Param("keyword") String keyword,
            @Param("missedOnly") boolean missedOnly, @Param("withdrawnDisplayName") String withdrawnDisplayName,
            @Param("sevenDaysAgo") Instant sevenDaysAgo, @Param("periodNanos") long periodNanos, Pageable pageable);

    @Query("""
            select s.id as surveyId,
                count(r.id) filter (where r.status = CONFIRMED) as confirmedCount,
                count(r.id) filter (where r.status = IN_PROGRESS and r.expiresAt > :now) as inProgressCount,
                count(r.id) filter (where r.status = EXPIRED or (r.status = IN_PROGRESS and r.expiresAt <= :now))
                    as expiredCount,
                count(r.id) filter (where r.status = REJECTED) as rejectedCount,
            """ + RECRUITMENT_REACHED_AT + """
                as reachedAt,
                count(r.perceivedDuration) filter (where r.status = CONFIRMED) as perceivedCount,
                count(r.id) filter (where r.status = CONFIRMED
                    and r.perceivedDuration in (MUCH_LONGER, SLIGHTLY_LONGER)) as longCount,
                exists (select 1 from AdminSurveyDurationMeasurement m where m.surveyId = s.id) as reviewed
            from Survey s
            left join SurveyResponse r on r.survey = s
            where s.id in :surveyIds
            group by s.id
            """)
    List<RecruitmentStats> findRecruitmentStats(@Param("surveyIds") List<Long> surveyIds, @Param("now") Instant now);

    @Query("""
            select stats.userId as userId, min(stats.createdAt) as firstSurveyAt, max(stats.createdAt) as lastSurveyAt,
                count(*) as surveyCount, min(stats.reachedAt) as firstReachedAt
            from (
                select s.user.userId as userId, s.createdAt as createdAt,
                    case when s.initialTargetCount > 0 then
            """ + RECRUITMENT_REACHED_AT + """
                    end as reachedAt
                from Survey s
                left join SurveyResponse r on r.survey = s and r.status = CONFIRMED and r.submittedAt is not null
                    and s.initialTargetCount > 0
                where s.user.userId in :userIds and s.surveyType = GENERAL
                group by s.id
            ) stats
            group by stats.userId
            """)
    List<UserSurveyProgress> findUserSurveyProgress(@Param("userIds") List<UUID> userIds);

    interface UserSurveyProgress {
        UUID getUserId();
        Instant getFirstSurveyAt();
        Instant getLastSurveyAt();
        long getSurveyCount();
        @Nullable Instant getFirstReachedAt();
    }

    @Query("""
            select s.createdAt as createdAt, s.initialTargetCount as initialTargetCount,
                count(r.id) filter (where timestampdiff(nanosecond, s.createdAt, r.submittedAt) <= :threeDaysNanos)
                    as threeDayCount,
                count(r.id) filter (where timestampdiff(nanosecond, s.createdAt, r.submittedAt) <= :fiveDaysNanos)
                    as fiveDayCount,
                count(r.id) as sevenDayCount
            from Survey s
            left join SurveyResponse r on r.survey = s and r.status = CONFIRMED
                and timestampdiff(nanosecond, s.createdAt, r.submittedAt) <= :sevenDaysNanos
            where s.surveyType = GENERAL and s.initialTargetCount > 0
                and s.createdAt >= :launchStart and s.createdAt < :cohortEnd and s.createdAt <= :threeDaysAgo
            group by s.id
            """)
    List<RecruitmentMilestones> findRecruitmentMilestones(@Param("launchStart") Instant launchStart,
            @Param("cohortEnd") Instant cohortEnd, @Param("threeDaysAgo") Instant threeDaysAgo,
            @Param("threeDaysNanos") long threeDaysNanos, @Param("fiveDaysNanos") long fiveDaysNanos,
            @Param("sevenDaysNanos") long sevenDaysNanos);

    interface RecruitmentMilestones {
        Instant getCreatedAt();
        int getInitialTargetCount();
        long getThreeDayCount();
        long getFiveDayCount();
        long getSevenDayCount();
    }

    interface RecruitmentRow {
        long getSurveyId();
        String getTitle();
        String getExternalUrl();
        Instant getCreatedAt();
        @Nullable String getRegistrantNickname();
        SurveyStatus getStatus();
        int getDurationMinutes();
        @Nullable Integer getInitialTargetCount();
        int getTargetCount();
        @Nullable Instant getClosedAt();
        @Nullable String getRewardDescription();
        @Nullable Integer getMinAge();
        @Nullable Integer getMaxAge();
        @Nullable String getTargetDescription();
    }

    interface RecruitmentStats {
        long getSurveyId();
        long getConfirmedCount();
        long getInProgressCount();
        long getExpiredCount();
        long getRejectedCount();
        @Nullable Instant getReachedAt();
        long getPerceivedCount();
        long getLongCount();
        boolean getReviewed();
    }

    @Query("""
            select s from Survey s
            where s.user.userId = :userId and (
                :beforeId is null or s.createdAt < :beforeTime
                or (s.createdAt = :beforeTime and s.id < :beforeId)
            )
            order by s.createdAt desc, s.id desc
            """)
    List<Survey> findRegisteredPage(@Param("userId") UUID userId,
            @Param("beforeTime") @Nullable Instant beforeTime, @Param("beforeId") @Nullable Long beforeId, Limit limit);

    @Query("""
            select s from Survey s
            where s.status = OPEN and s.user.userId <> :userId
                and (s.surveyType <> SIGNUP_BENEFIT or not exists (
                    select 1 from SignupBonus bonus where bonus.user.userId = :userId
                ))
                and not exists (
                    select 1 from SurveyHidden hidden
                    where hidden.user.userId = :userId and hidden.survey = s
                )
                and not exists (
                    select 1 from SurveyResponse response
                    where response.user.userId = :userId and response.survey = s
                        and (response.submittedAt is not null or response.status in (CONFIRMED, REJECTED))
                )
            """)
    List<Survey> findOpenRecommendationSurveys(@Param("userId") UUID userId);

    Optional<Survey> findByIdAndUser_UserId(long id, UUID userId);

    @Modifying
    @Query("""
            update Survey survey set survey.lastViewedResponseSubmittedAt = :submittedAt
            where survey.id = :id and (survey.lastViewedResponseSubmittedAt is null
                or survey.lastViewedResponseSubmittedAt < :submittedAt)
            """)
    void advanceViewedResponse(@Param("id") long id, @Param("submittedAt") Instant submittedAt);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Survey> findForUpdateById(long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Survey> findForUpdateByIdAndUser_UserId(long id, UUID userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select s from Survey s
            where (s.user.userId = :userId and s.status = OPEN)
                or exists (
                    select 1 from SurveyResponse r
                    where r.survey = s and r.user.userId = :userId
                        and r.status = IN_PROGRESS and r.submittedAt is null
                        and (r.expiresAt > :now or r.closeRefundPending = true)
                )
            order by s.id
            """)
    List<Survey> findForUpdateOnWithdrawal(@Param("userId") UUID userId, @Param("now") Instant now);
}
