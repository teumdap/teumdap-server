package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.config.WebPushProperties;
import com.formasiserver.domain.notification.dto.NotificationResponse;
import com.formasiserver.domain.notification.entity.Notification;
import com.formasiserver.domain.notification.entity.Notification.Type;
import com.formasiserver.domain.notification.entity.WebPushSuppressionReason;
import com.formasiserver.domain.notification.repository.NotificationRepository;
import com.formasiserver.domain.notification.repository.NotificationRepository.PushTarget;
import com.formasiserver.domain.notification.repository.WebPushDeliveryRepository;
import com.formasiserver.domain.survey.entity.Report;
import com.formasiserver.domain.survey.entity.Survey;
import com.formasiserver.domain.survey.entity.SurveyResponse;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import com.formasiserver.global.response.CursorSliceResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class NotificationService {

    private static final Duration RETENTION = Duration.ofDays(30);
    private static final int MAX_PAGE_SIZE = 50;

    private final NotificationRepository repository;
    private final WebPushDeliveryRepository deliveryRepository;
    private final WebPushProperties webPushProperties;

    @Transactional
    public void recordNewSurveyResponse(Survey survey, long responseId, Instant confirmedAt) {
        recordForSurveyOwner(survey, Type.NEW_SURVEY_RESPONSE, responseId, null, confirmedAt);
    }

    @Transactional
    public void recordSurveyGoalReached(Survey survey, long finalResponseId, Instant reachedAt) {
        recordForSurveyOwner(survey, Type.SURVEY_GOAL_REACHED, finalResponseId, null, reachedAt);
    }

    @Transactional
    public void recordReportDecision(Report report) {
        SurveyResponse response = report.getSurveyResponse();
        Survey survey = response.getSurvey();
        long reportId = report.getId();
        Instant processedAt = report.getProcessedAt();
        switch (report.getStatus()) {
            case RECLAIMED -> {
                recordForSurveyOwner(survey, Type.REPORT_ACCEPTED, reportId, response.getId(), processedAt);
                record(response.getUser().getUserId(), survey, Type.RESPONSE_RECLAIMED, reportId,
                        null, reportId, processedAt);
            }
            case REJECTED -> recordForSurveyOwner(survey, Type.REPORT_REJECTED, reportId, response.getId(), processedAt);
            default -> throw new IllegalArgumentException("신고 반환 또는 반려가 완료되어야 합니다.");
        }
    }

    @Transactional
    public void recordReportCancellation(Report report) {
        Integer reporterDebitedMinutes = report.getReporterDebitedMinutes();
        if (reporterDebitedMinutes == null || reporterDebitedMinutes <= 0) {
            return;
        }

        SurveyResponse response = report.getSurveyResponse();
        recordForSurveyOwner(response.getSurvey(), Type.REPORT_CANCELED, report.getId(), response.getId(),
                report.getCanceledAt());
    }

    @Transactional
    public void recordSignupBonusExpiryReminder(UUID recipientId, long bonusId, int daysUntilExpiry,
            Instant bonusExpiresAt, Instant now) {
        String eventKey = bonusId + ":" + daysUntilExpiry;
        Instant maxPushExpiry = now.plus(Duration.ofDays(1));
        Instant pushExpiresAt = bonusExpiresAt.isBefore(maxPushExpiry) ? bonusExpiresAt : maxPushExpiry;
        record(recipientId, Type.SIGNUP_BONUS_EXPIRING, eventKey, null, null, null, null,
                daysUntilExpiry, pushExpiresAt, now);
    }

    private void recordForSurveyOwner(Survey survey, Type type, long eventId, Long responseId, Instant now) {
        if (!survey.isSeedSurvey()) {
            record(survey.getUser().getUserId(), survey, type, eventId, responseId, null, now);
        }
    }

    private void record(UUID recipientId, Survey survey, Type notificationType, long eventId,
            Long responseId, Long reportId, Instant now) {
        record(recipientId, notificationType, Long.toString(eventId), survey.getId(), survey.getTitle(),
                responseId, reportId, null, null, now);
    }

    private void record(UUID recipientId, Type notificationType, String eventKey, Long surveyId,
            String surveyTitle, Long responseId, Long reportId, Integer daysUntilExpiry, Instant pushExpiresAt,
            Instant now) {
        String type = notificationType.name();
        int inserted = repository.insertOnce(recipientId, type, eventKey, surveyId, surveyTitle,
                responseId, reportId, daysUntilExpiry, pushExpiresAt, now);
        if (inserted == 1) {
            prepareWebPush(recipientId, type, eventKey, now);
        }
    }

    private void prepareWebPush(UUID recipientId, String type, String eventKey, Instant now) {
        List<PushTarget> targets = repository.findPushTargets(recipientId, type, eventKey);
        PushTarget recipient = targets.getFirst();
        long notificationId = recipient.getNotificationId();

        if (!recipient.isNotificationEnabled()) {
            repository.recordPushSuppression(notificationId, WebPushSuppressionReason.NOTIFICATIONS_DISABLED);
            return;
        }
        // 활성 브라우저가 없으면 LEFT JOIN 결과에는 FID가 비어 있는 행 하나만 남는다.
        if (recipient.getFid() == null) {
            repository.recordPushSuppression(notificationId, WebPushSuppressionReason.NO_ACTIVE_REGISTRATION);
            return;
        }
        if (webPushProperties.enabled() && recipient.isActive()) {
            for (PushTarget target : targets) {
                deliveryRepository.enqueue(notificationId, target.getFid(), target.getRegistrationUpdatedAt(),
                        recipient.getNotificationSettingsRevision(), now);
            }
        }
    }

    @Transactional(readOnly = true)
    public CursorSliceResponse<NotificationResponse> findPage(UUID recipientId, @Nullable Long cursor, int size) {
        if (size < 1 || size > MAX_PAGE_SIZE || (cursor != null && cursor < 1)) {
            throw new ApiException(ErrorCode.INVALID_REQUEST);
        }
        Instant cutoff = Instant.now().minus(RETENTION);
        Limit limit = Limit.of(size + 1);
        List<Notification> page;
        if (cursor == null) {
            page = repository.findByRecipientIdAndCreatedAtGreaterThanEqualOrderByCreatedAtDescIdDesc(
                    recipientId, cutoff, limit);
        } else {
            page = repository.findByIdAndRecipientIdAndCreatedAtGreaterThanEqual(cursor, recipientId, cutoff)
                    .map(anchor -> repository.findPageBefore(recipientId, cutoff, anchor.getCreatedAt(),
                            anchor.getId(), limit))
                    .orElseGet(List::of);
        }

        boolean hasNext = page.size() > size;
        String nextCursor = hasNext ? page.get(size - 1).getId().toString() : null;
        List<NotificationResponse> content = page.stream().limit(size).map(NotificationResponse::from).toList();
        return new CursorSliceResponse<>(content,
                new CursorSliceResponse.PageInfo(size, content.size(), nextCursor, hasNext),
                new CursorSliceResponse.Sort(true, "NEWEST", "DESC"));
    }

    @Transactional(readOnly = true)
    public boolean hasUnread(UUID recipientId) {
        return repository.existsByRecipientIdAndCreatedAtGreaterThanEqualAndReadAtIsNull(
                recipientId, Instant.now().minus(RETENTION));
    }

    @Transactional
    public void markRead(UUID recipientId, long notificationId) {
        Instant now = Instant.now();
        if (repository.markRead(notificationId, recipientId, now.minus(RETENTION), now) == 0) {
            throw new ApiException(ErrorCode.NOT_FOUND);
        }
    }

    @Transactional
    public void deleteExpired() {
        repository.deleteExpired(Instant.now().minus(RETENTION));
    }
}
