package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.repository.WebPushRegistrationRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WebPushRegistrationService {

    private final WebPushRegistrationRepository repository;

    @Transactional
    public void register(UUID userId, String fid) {
        repository.register(fid, userId);
    }

    @Transactional
    public void unregister(UUID userId, String fid) {
        repository.unregister(fid, userId);
    }
}
