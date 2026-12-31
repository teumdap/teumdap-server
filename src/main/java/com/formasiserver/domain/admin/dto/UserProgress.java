package com.formasiserver.domain.admin.dto;

import com.formasiserver.domain.user.entity.UserStatus;
import java.time.Instant;
import java.util.UUID;

public record UserProgress(UUID userId, UserStatus status, String nickname, Instant signedUpAt,
        Instant profileCreatedAt, Instant bonusGrantedAt, Instant firstConfirmedAt,
        Instant firstSurveyAt, Instant firstReachedAt, Instant lastActivityAt,
        long balanceMinutes, long confirmedCount, long surveyCount, int bonusBalanceMinutes,
        Instant bonusExpiresAt, Instant bonusReclaimedAt) {
}
