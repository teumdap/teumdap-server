package com.formasiserver.domain.admin.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.formasiserver.domain.admin.dto.UserProgress;
import com.formasiserver.domain.user.entity.UserStatus;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AdminUserProgressBonusTest {

    private static final Instant GRANTED_AT = Instant.parse("2026-12-01T16:00:00Z");
    private static final Instant EXPIRES_AT = GRANTED_AT.plus(30, ChronoUnit.DAYS);

    @Test
    void usesKoreanCalendarDaysAndExpiresAtTheExactTimestamp() {
        UserProgress user = progress(5, null);
        Instant koreanMidnight = Instant.parse("2026-12-31T15:00:00Z");

        assertThat(AdminService.bonusRemainingDays(user, GRANTED_AT.minusNanos(1))).isNull();
        assertThat(AdminService.bonusRemainingDays(user, GRANTED_AT)).isEqualTo(30);
        assertThat(AdminService.bonusRemainingDays(user, koreanMidnight.minusNanos(1))).isEqualTo(1);
        assertThat(AdminService.bonusRemainingDays(user, koreanMidnight)).isZero();
        assertThat(AdminService.bonusRemainingDays(user, EXPIRES_AT.minusNanos(1))).isZero();
        assertThat(AdminService.bonusRemainingDays(user, EXPIRES_AT)).isNull();
    }

    @Test
    void omitsDaysForSpentOrReclaimedBonuses() {
        Instant now = GRANTED_AT.plusSeconds(60);

        assertThat(AdminService.bonusRemainingDays(progress(0, null), now)).isNull();
        assertThat(AdminService.bonusRemainingDays(progress(5, now), now)).isNull();
    }

    private UserProgress progress(int bonusBalanceMinutes, Instant reclaimedAt) {
        return new UserProgress(UUID.randomUUID(), UserStatus.ACTIVE, null, GRANTED_AT, GRANTED_AT, GRANTED_AT,
                null, null, null, null, bonusBalanceMinutes, 0, 0, bonusBalanceMinutes, EXPIRES_AT, reclaimedAt);
    }
}
