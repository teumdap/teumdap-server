package com.formasiserver.domain.notification.entity;

public enum WebPushDeliveryStatus {
    PENDING,
    ATTEMPTED,
    SENT,
    FAILED,
    INVALID_REGISTRATION,
    SKIPPED
}
