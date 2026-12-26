package com.formasiserver.domain.admin.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record AdminReportCancelRequest(
        @NotNull
        @Schema(description = "시간 복구 재원. 일반적으로 OPERATOR_ACCOUNT를 선택합니다. REPORTER_ACCOUNT는 신고 사유에 오류가 확인된 일반 설문에만 사용합니다.",
                example = "OPERATOR_ACCOUNT")
        FundingSource fundingSource
) {

    public enum FundingSource {
        OPERATOR_ACCOUNT,
        REPORTER_ACCOUNT
    }
}
