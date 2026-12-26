package com.formasiserver.domain.notification.service;

import com.formasiserver.domain.helptime.repository.SignupBonusRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class SignupBonusExpiryReminderScheduler {

    private static final String KOREA_ZONE = "Asia/Seoul";
    private static final List<Integer> REMINDER_DAYS = List.of(14, 7, 3, 1);

    private final SignupBonusRepository signupBonusRepository;
    private final NotificationService notificationService;

    @Scheduled(cron = "0 0 9 * * *", zone = KOREA_ZONE)
    public void remindExpiringBonuses() {
        remindExpiringBonuses(Instant.now());
    }

    void remindExpiringBonuses(Instant now) {
        ZoneId zone = ZoneId.of(KOREA_ZONE);
        LocalDate today = now.atZone(zone).toLocalDate();
        for (int daysUntilExpiry : REMINDER_DAYS) {
            LocalDate expiryDate = today.plusDays(daysUntilExpiry);
            Instant fromInclusive = expiryDate.atStartOfDay(zone).toInstant();
            Instant toExclusive = expiryDate.plusDays(1).atStartOfDay(zone).toInstant();

            for (var recipient : signupBonusRepository.findExpiryReminderRecipients(now, fromInclusive, toExclusive)) {
                try {
                    notificationService.recordSignupBonusExpiryReminder(
                            recipient.getUserId(), recipient.getBonusId(), daysUntilExpiry,
                            recipient.getExpiresAt(), now);
                } catch (RuntimeException exception) {
                    log.error("가입 혜택 만료 알림 생성 실패 bonusId={} daysUntilExpiry={}",
                            recipient.getBonusId(), daysUntilExpiry, exception);
                }
            }
        }
    }
}
