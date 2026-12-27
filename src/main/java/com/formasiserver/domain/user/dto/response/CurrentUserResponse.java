package com.formasiserver.domain.user.dto.response;

import com.formasiserver.domain.user.entity.UserRole;
import com.formasiserver.domain.user.entity.UserStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

@Schema(description = "로그인한 사용자의 기본 정보, 도움 시간과 알림 설정")
public record CurrentUserResponse(
        @Schema(description = "사용자 ID", example = "e7cc72fc-8b37-44eb-a154-051f5652a9bd") UUID userId,
        @Schema(description = "닉네임입니다. 등록 전에는 null입니다.", example = "폼앗이24") @Nullable String nickname,
        @Schema(description = "만 나이입니다. 생년월일이 없으면 null입니다.", example = "24") @Nullable Integer age,
        @Schema(description = """
                계정 상태입니다. PENDING이면 온보딩이 필요합니다.

                - `PENDING` 온보딩 대기
                - `ACTIVE` 활성
                - `SUSPENDED` 정지
                - `WITHDRAWN` 탈퇴
                """, example = "ACTIVE") UserStatus status,
        @Schema(description = "계정 역할입니다. USER는 일반 사용자, ADMIN은 관리자입니다. BONUS_ISSUER는 내부 운영 계정입니다.",
                example = "USER") UserRole role,
        @Schema(description = "현재 도움 시간 잔액(분)", example = "30") long helpTimeMinutes,
        @Schema(description = "전체 알림 수신 설정", example = "true") boolean notificationEnabled
) {
}
