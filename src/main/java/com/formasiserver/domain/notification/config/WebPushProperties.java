package com.formasiserver.domain.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("notification.web-push")
public record WebPushProperties(boolean enabled, String projectId) {
}
