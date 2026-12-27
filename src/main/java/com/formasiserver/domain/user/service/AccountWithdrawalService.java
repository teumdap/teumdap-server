package com.formasiserver.domain.user.service;

import com.formasiserver.domain.notification.service.WebPushRegistrationService;
import com.formasiserver.domain.survey.service.SurveyService;
import com.formasiserver.domain.user.entity.User;
import com.formasiserver.domain.user.entity.UserRole;
import com.formasiserver.domain.user.entity.UserStatus;
import com.formasiserver.domain.user.repository.ProfileChangeLogRepository;
import com.formasiserver.domain.user.repository.UserProfileFieldRepository;
import com.formasiserver.domain.user.repository.UserProfilePetRepository;
import com.formasiserver.domain.user.repository.UserProfileRepository;
import com.formasiserver.domain.user.repository.UserRepository;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AccountWithdrawalService {

    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final UserProfileFieldRepository fieldRepository;
    private final UserProfilePetRepository petRepository;
    private final ProfileChangeLogRepository changeLogRepository;
    private final SurveyService surveyService;
    private final WebPushRegistrationService pushRegistrationService;

    @Transactional
    public void withdraw(UUID userId) {
        User user = userRepository.findByUserId(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        withdraw(user);
    }

    @Transactional
    public void withdrawByKakaoId(String kakaoId) {
        userRepository.findByKakaoIdForUpdate(kakaoId).ifPresent(this::withdraw);
    }

    private void withdraw(User user) {
        if (user.getRole() == UserRole.BONUS_ISSUER) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        if (user.getStatus() != UserStatus.WITHDRAWN) {
            UUID userId = user.getUserId();
            surveyService.settleSurveysOnWithdrawal(userId);
            fieldRepository.deleteByUserId(userId);
            petRepository.deleteByUserId(userId);
            changeLogRepository.deleteByUserId(userId);
            profileRepository.deleteById(userId);
            pushRegistrationService.unregisterAll(userId);
            user.withdraw();
        }
    }
}
