package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.config.WebPushProperties;
import com.formasiserver.domain.notification.dto.NotificationResponse;
import com.formasiserver.domain.notification.entity.Notification;
import com.formasiserver.domain.notification.repository.NotificationRepository;
import com.formasiserver.domain.notification.repository.WebPushDeliveryRepository;
import com.formasiserver.domain.survey.entity.Survey;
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
        if (survey.isSeedSurvey()) {
            return;
        }
        UUID recipientId = survey.getUser().getUserId();
        String type = Notification.Type.NEW_SURVEY_RESPONSE.name();
        String eventKey = Long.toString(responseId);
        int inserted = repository.insertOnce(recipientId, type, eventKey, survey.getId(), survey.getTitle(),
                confirmedAt);
        if (inserted == 1 && webPushProperties.enabled()) {
            deliveryRepository.enqueueForNotification(recipientId, type, eventKey);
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
