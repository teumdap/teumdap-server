package com.formasiserver.domain.auth.controller;

import com.formasiserver.domain.auth.security.AuthProperties;
import com.formasiserver.domain.user.service.AccountWithdrawalService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/auth/kakao")
public class KakaoWebhookController {

    private static final Set<String> REFERRER_TYPES = Set.of("ACCOUNT_DELETE", "FORCED_ACCOUNT_DELETE",
            "UNLINK_FROM_ADMIN", "UNLINK_FROM_APPS", "INCOMPLETE_SIGN_UP");

    private final AuthProperties authProperties;
    private final AccountWithdrawalService accountWithdrawalService;

    @PostMapping(path = "/unlink", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    public ResponseEntity<Void> unlink(
            @RequestHeader(name = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestParam("app_id") String appId,
            @RequestParam("user_id") String kakaoId,
            @RequestParam("referrer_type") String referrerType) {
        if (!isAuthorized(authorization, appId)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!kakaoId.matches("[0-9]{1,19}") || !REFERRER_TYPES.contains(referrerType)) {
            return ResponseEntity.badRequest().build();
        }

        try {
            accountWithdrawalService.withdrawByKakaoId(kakaoId);
        } catch (RuntimeException exception) {
            // Kakao requires a 200 response even when processing a valid callback fails.
            log.error("Account withdrawal failed for an authenticated Kakao unlink webhook ({})",
                    exception.getClass().getSimpleName());
        }
        return ResponseEntity.ok().build();
    }

    private boolean isAuthorized(String authorization, String appId) {
        String adminKey = authProperties.kakaoAdminKey();
        String expectedAppId = authProperties.kakaoAppId();
        if (authorization == null || !StringUtils.hasText(adminKey)
                || !StringUtils.hasText(expectedAppId) || !expectedAppId.equals(appId)) {
            return false;
        }
        byte[] expected = ("KakaoAK " + adminKey).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, authorization.getBytes(StandardCharsets.UTF_8));
    }
}
