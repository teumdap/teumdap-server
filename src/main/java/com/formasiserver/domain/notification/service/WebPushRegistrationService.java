package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.notification.repository.WebPushRegistrationRepository;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.entity.UserStatus;
import com.formasiserver.domain.user.repository.UserRepository;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class WebPushRegistrationService {

    private final WebPushRegistrationRepository repository;
    private final UserRepository userRepository;

    @Transactional
    public void register(UUID userId, String fid) {
        User user = userRepository.findByUserId(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (user.getStatus() == UserStatus.WITHDRAWN) {
            throw new ApiException(ErrorCode.ACCOUNT_WITHDRAWN);
        }
        repository.register(fid, userId);
    }

    @Transactional
    public void unregister(UUID userId, String fid) {
        repository.unregister(fid, userId);
    }

    @Transactional
    public void unregisterAll(UUID userId) {
        repository.unregisterAll(userId);
    }
}
