package com.formasiserver.domain.notification.entity;

import com.formasiserver.global.entity.BaseTimeEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WebPushDelivery extends BaseTimeEntity {

    @Id
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "notification_id", nullable = false)
    private Notification notification;

    @Column(nullable = false, length = 22)
    private String fid;

    @Column(nullable = false)
    private Instant registrationUpdatedAt;

    @Column(nullable = false)
    private long notificationSettingsRevision;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private WebPushDeliveryStatus status;

    @Column(nullable = false)
    private int attemptCount;

    // PENDING의 재시도 시각 또는 ATTEMPTED의 선점 만료 시각이다.
    private Instant availableAt;

    public void beginAttempt(Instant leaseExpiresAt) {
        status = WebPushDeliveryStatus.ATTEMPTED;
        attemptCount++;
        availableAt = leaseExpiresAt;
    }

    public void close(WebPushDeliveryStatus status) {
        this.status = status;
        availableAt = null;
    }
}
