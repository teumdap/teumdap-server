package com.formasiserver.domain.notification.controller;

import com.formasiserver.domain.auth.security.AuthenticatedUser;
import com.formasiserver.domain.notification.dto.NotificationResponse;
import com.formasiserver.domain.notification.dto.UnreadNotificationResponse;
import com.formasiserver.domain.notification.dto.WebPushRegistrationRequest;
import com.formasiserver.domain.notification.service.NotificationService;
import com.formasiserver.domain.notification.service.WebPushRegistrationService;
import com.formasiserver.global.response.BaseResponse;
import com.formasiserver.global.response.CursorSliceResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/notifications")
@RequiredArgsConstructor
public class NotificationController implements NotificationApi {

    private final NotificationService service;
    private final WebPushRegistrationService pushRegistrationService;

    @Override
    @GetMapping
    public ResponseEntity<BaseResponse<CursorSliceResponse<NotificationResponse>>> findPage(
            @AuthenticationPrincipal AuthenticatedUser principal,
            @RequestParam(name = "cursor", required = false) @Nullable Long cursor,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(service.findPage(principal.userId(), cursor, size)));
    }

    @Override
    @GetMapping("/unread")
    public ResponseEntity<BaseResponse<UnreadNotificationResponse>> hasUnread(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(BaseResponse.success(new UnreadNotificationResponse(service.hasUnread(principal.userId()))));
    }

    @Override
    @PatchMapping("/{notificationId}/read")
    public BaseResponse<Void> markRead(@AuthenticationPrincipal AuthenticatedUser principal,
            @PathVariable("notificationId") long notificationId) {
        service.markRead(principal.userId(), notificationId);
        return BaseResponse.success(null);
    }

    @Override
    @PutMapping("/push-registrations")
    public BaseResponse<Void> registerWebPush(@AuthenticationPrincipal AuthenticatedUser principal,
            @Valid @RequestBody WebPushRegistrationRequest request) {
        pushRegistrationService.register(principal.userId(), request.fid());
        return BaseResponse.success(null);
    }
}
