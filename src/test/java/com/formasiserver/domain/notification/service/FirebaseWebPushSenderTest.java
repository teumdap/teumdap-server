package com.formasiserver.domain.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.formasiserver.domain.notification.entity.Notification;
import com.formasiserver.domain.notification.entity.Notification.Type;
import com.formasiserver.domain.notification.entity.WebPushDelivery;
import com.formasiserver.domain.notification.entity.WebPushDeliveryStatus;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.Message;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class FirebaseWebPushSenderTest {

    private final FirebaseMessaging messaging = mock(FirebaseMessaging.class);
    private final FirebaseWebPushSender sender = new FirebaseWebPushSender(messaging);

    @ParameterizedTest
    @CsvSource({
            "NEW_SURVEY_RESPONSE, 새 응답이 도착했어요, 설문에 응답 1건이 들어왔어요.",
            "SURVEY_GOAL_REACHED, 모집이 완료됐어요, 목표 인원이 모두 채워져 설문이 마감됐어요.",
            "REPORT_ACCEPTED, 신고 처리 결과가 나왔어요 🚨, 신고가 인정되어 도움 시간이 돌아왔어요.",
            "REPORT_REJECTED, 신고 처리 결과가 나왔어요 🚨, 신고가 반려됐어요.",
            "REPORT_CANCELED, 신고가 취소됐어요 🚨, 응답자의 이의 제기가 인정돼 돌려받은 시간이 차감됐어요.",
            "RESPONSE_RECLAIMED, 도움 시간이 회수됐어요 🚨, 신고 처리로 응답 1건의 도움 시간이 회수됐어요."
    })
    void sendsTypeSpecificCopyWithTheNotificationIdAsTag(Type type, String title, String body) throws Exception {
        when(messaging.send(any())).thenReturn("accepted");

        assertThat(sender.send(delivery(type, Instant.now(), null, null)).status())
                .isEqualTo(WebPushDeliveryStatus.SENT);

        Message message = sentMessage();
        assertThat(ReflectionTestUtils.getField(message, "data"))
                .isEqualTo(Map.of("notificationId", "42", "type", type.name()));
        assertThat(webPushField(message, "notification")).isEqualTo(Map.of(
                "title", title, "body", body, "tag", "42", "renotify", false));
        assertThat(webPushField(message, "headers")).isNull();
    }

    @Test
    void sendsJustTheRemainingLifetimeAndIncludesTheReminderDays() throws Exception {
        Instant now = Instant.now();
        when(messaging.send(any())).thenReturn("accepted");

        assertThat(sender.send(delivery(Type.SIGNUP_BONUS_EXPIRING, now.minus(23, ChronoUnit.HOURS),
                now.plusSeconds(2400), 3)).status()).isEqualTo(WebPushDeliveryStatus.SENT);

        Message message = sentMessage();
        assertThat(webPushField(message, "notification")).isEqualTo(Map.of(
                "title", "신규 가입 혜택이 곧 끝나요", "body", "남은 혜택 시간이 3일 뒤에 사라져요.",
                "tag", "42", "renotify", false));
        Map<?, ?> headers = (Map<?, ?>) webPushField(message, "headers");
        assertThat(Long.parseLong((String) headers.get("TTL"))).isBetween(2300L, 2400L);
    }

    @Test
    void skipsExpiredRemindersIncludingLegacyRows() {
        Instant now = Instant.now();
        Instant yesterdayInKorea = now.atZone(ZoneId.of("Asia/Seoul")).toLocalDate().minusDays(1)
                .atTime(23, 59).atZone(ZoneId.of("Asia/Seoul")).toInstant();

        assertThat(sender.send(delivery(Type.SIGNUP_BONUS_EXPIRING, now.minusSeconds(60), now.minusSeconds(1),
                1)).status()).isEqualTo(WebPushDeliveryStatus.SKIPPED);
        assertThat(sender.send(delivery(Type.SIGNUP_BONUS_EXPIRING, yesterdayInKorea, null, 1)).status())
                .isEqualTo(WebPushDeliveryStatus.SKIPPED);
        verifyNoInteractions(messaging);
    }

    private WebPushDelivery delivery(Type type, Instant createdAt, Instant pushExpiresAt,
            Integer daysUntilExpiry) {
        Notification notification = mock(Notification.class);
        when(notification.getId()).thenReturn(42L);
        when(notification.getType()).thenReturn(type);
        when(notification.getCreatedAt()).thenReturn(createdAt);
        when(notification.getPushExpiresAt()).thenReturn(pushExpiresAt);
        when(notification.getDaysUntilExpiry()).thenReturn(daysUntilExpiry);
        WebPushDelivery delivery = mock(WebPushDelivery.class);
        when(delivery.getFid()).thenReturn("c" + "1".repeat(21));
        when(delivery.getNotification()).thenReturn(notification);
        return delivery;
    }

    private Message sentMessage() throws Exception {
        ArgumentCaptor<Message> message = ArgumentCaptor.forClass(Message.class);
        verify(messaging).send(message.capture());
        return message.getValue();
    }

    private Object webPushField(Message message, String field) {
        return ReflectionTestUtils.getField(ReflectionTestUtils.getField(message, "webpushConfig"), field);
    }
}
