package com.formasiserver.domain.user.dto.response;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

public record SignupBenefitModalDismissalResponse(
        @Schema(description = "가입 혜택 모달에서 처음 ‘나중에’를 선택한 시각", example = "2026-12-27T03:00:00Z")
        Instant signupBenefitModalDismissedAt
) {
}
