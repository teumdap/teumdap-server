package com.formasiserver.domain.user.service;

import com.formasiserver.domain.auth.oauth.KakaoClient;
import com.formasiserver.domain.user.entity.UserRole;
import com.formasiserver.domain.user.entity.UserStatus;
import com.formasiserver.domain.user.repository.UserRepository;
import com.formasiserver.domain.user.repository.UserRepository.KakaoWithdrawalTarget;
import com.formasiserver.global.exception.ApiException;
import com.formasiserver.global.exception.ErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class KakaoAccountService {

    private final UserRepository userRepository;
    private final KakaoClient kakaoClient;
    private final AccountWithdrawalService accountWithdrawalService;

    public void withdraw(UUID userId) {
        KakaoWithdrawalTarget user = userRepository.findKakaoWithdrawalTarget(userId)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        if (user.getRole() == UserRole.BONUS_ISSUER) {
            throw new ApiException(ErrorCode.FORBIDDEN);
        }
        if (user.getStatus() == UserStatus.WITHDRAWN) {
            return;
        }
        String kakaoId = user.getKakaoId();
        if (kakaoId == null) {
            throw new ApiException(ErrorCode.KAKAO_UNLINK_UNAVAILABLE);
        }
        kakaoClient.unlink(kakaoId);
        accountWithdrawalService.withdraw(userId);
    }
}
