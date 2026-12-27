package com.formasiserver.domain.survey.repository;

import com.formasiserver.domain.survey.entity.Survey;
import jakarta.persistence.LockModeType;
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
