package com.formasiserver.domain.notification.controller;

import static com.formasiserver.global.config.SwaggerConfig.BEARER_AUTH;

import com.formasiserver.domain.auth.security.AuthenticatedUser;
import com.formasiserver.domain.notification.dto.NotificationResponse;
import com.formasiserver.domain.notification.dto.UnreadNotificationResponse;
import com.formasiserver.domain.notification.dto.WebPushRegistrationRequest;
import com.formasiserver.global.response.BaseResponse;
import com.formasiserver.global.response.CursorSliceResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;

@Tag(name = "Notification")
@SecurityRequirement(name = BEARER_AUTH)
@ApiResponse(responseCode = "401", description = "유효한 Access 토큰이 필요합니다.")
public interface NotificationApi {

    @Operation(summary = "내 알림 목록 조회", description = "최근 30일의 알림을 최신순으로 조회합니다.")
    @ApiResponse(responseCode = "200", description = "알림 목록 조회 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "커서 또는 페이지 크기가 올바르지 않습니다.")
    ResponseEntity<BaseResponse<CursorSliceResponse<NotificationResponse>>> findPage(
            @Parameter(hidden = true) AuthenticatedUser principal,
            @Parameter(description = "직전 응답의 data.pageInfo.nextCursor. 첫 페이지에서는 생략합니다.")
            @Nullable Long cursor,
            @Parameter(description = "페이지 크기. 1~50 사이의 값을 사용할 수 있습니다.") int size);

    @Operation(summary = "읽지 않은 알림 여부 조회")
    @ApiResponse(responseCode = "200", description = "읽지 않은 알림 여부 조회 성공", useReturnTypeSchema = true)
    ResponseEntity<BaseResponse<UnreadNotificationResponse>> hasUnread(
            @Parameter(hidden = true) AuthenticatedUser principal);

    @Operation(summary = "알림 한 건 읽음 처리", description = "이미 읽은 알림의 최초 읽음 시각을 유지합니다.")
    @ApiResponse(responseCode = "200", description = "읽음 처리 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "404", description = "최근 30일 이내의 내 알림에서 찾을 수 없습니다.")
    BaseResponse<Void> markRead(@Parameter(hidden = true) AuthenticatedUser principal, long notificationId);

    @Operation(summary = "웹 푸시 브라우저 등록", description = "현재 로그인 계정에 FID를 연결합니다. 같은 FID를 다시 등록하면 현재 계정에 연결됩니다.")
    @ApiResponse(responseCode = "200", description = "등록 성공", useReturnTypeSchema = true)
    @ApiResponse(responseCode = "400", description = "FID가 없거나 형식이 올바르지 않습니다.")
    BaseResponse<Void> registerWebPush(@Parameter(hidden = true) AuthenticatedUser principal,
            WebPushRegistrationRequest request);
}
