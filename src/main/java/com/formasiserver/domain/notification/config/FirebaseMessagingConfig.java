package com.formasiserver.domain.notification.config;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.messaging.FirebaseMessaging;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.util.Assert;

@Configuration
@ConditionalOnProperty(name = "notification.web-push.enabled", havingValue = "true")
@RequiredArgsConstructor
public class FirebaseMessagingConfig {

    private final WebPushProperties properties;

    @Bean(defaultCandidate = false)
    ThreadPoolTaskScheduler webPushTaskScheduler() {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("web-push-");
        return scheduler;
    }

    @Bean(destroyMethod = "delete")
    FirebaseApp webPushFirebaseApp() throws IOException {
        Assert.hasText(properties.projectId(), "FIREBASE_PROJECT_ID is required when web push is enabled");
        FirebaseOptions options = FirebaseOptions.builder()
                .setCredentials(GoogleCredentials.getApplicationDefault())
                .setProjectId(properties.projectId())
                .setConnectTimeout(5_000)
                .setReadTimeout(5_000)
                .setWriteTimeout(5_000)
                .build();
        return FirebaseApp.initializeApp(options, "web-push");
    }

    @Bean
    FirebaseMessaging firebaseMessaging(FirebaseApp webPushFirebaseApp) {
        return FirebaseMessaging.getInstance(webPushFirebaseApp);
    }
}
